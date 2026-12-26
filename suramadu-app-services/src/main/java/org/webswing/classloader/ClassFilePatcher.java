package org.webswing.classloader;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Makes the two small changes which the {@link SwingClassloader} needs directly in the bytes of a
 * class file: everything else stays exactly as the compiler has written it, including line numbers
 * and stack maps.
 *
 * @see <a href="https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-4.html">The class File
 *      Format</a>
 */
final class ClassFilePatcher {

  /** Names in the notation of the class file, for example java/lang/System, exit, (I)V */
  record MethodName(String owner, String name, String descriptor) {

    /** @param definition "java.lang.System exit (I)V" */
    static MethodName parse(String definition) {
      String[] parts = definition.split(" ");
      return new MethodName(parts[0].replace('.', '/'), parts[1], parts[2]);
    }
  }

  private static final int MAGIC = 0xCAFEBABE;
  private static final int POOL_COUNT = 8;
  private static final int MAX_POOL_COUNT = 0xFFFF;

  private static final int UTF8 = 1;
  private static final int CLASS = 7;
  private static final int METHOD_REF = 10;
  private static final int NAME_AND_TYPE = 12;

  private static final int TABLESWITCH = 170;
  private static final int LOOKUPSWITCH = 171;
  private static final int INVOKEVIRTUAL = 182;
  private static final int INVOKESPECIAL = 183;
  private static final int INVOKESTATIC = 184;
  private static final int WIDE = 196;
  private static final int IINC = 132;

  /** Length of each instruction including its opcode, 0 = depends on the content or invalid. */
  private static final byte[] LENGTH = new byte[256];

  static {
    Arrays.fill(LENGTH, 0, 202, (byte) 1);
    length(2, 16, 18, 21, 22, 23, 24, 25, 54, 55, 56, 57, 58, 169, 188);
    length(3, 17, 19, 20, IINC, 178, 179, 180, 181, INVOKEVIRTUAL, INVOKESPECIAL, INVOKESTATIC, 187,
        189, 192, 193, 198, 199);
    for (int branch = 153; branch <= 168; branch++) {
      LENGTH[branch] = 3;
    }
    length(4, 197);
    length(5, 185, 186, 200, 201);
    length(0, TABLESWITCH, LOOKUPSWITCH, WIDE);
  }

  private static void length(int length, int... opcodes) {
    for (int opcode : opcodes) {
      LENGTH[opcode] = (byte) length;
    }
  }

  private final byte[] source;
  /** Position of each constant behind its tag */
  private final int[] constants;
  private final int poolEnd;

  /** @throws IllegalArgumentException if this is not a class file */
  ClassFilePatcher(byte[] source) {
    this.source = source;
    if (source.length < POOL_COUNT + 2 || s4(0) != MAGIC) {
      throw new IllegalArgumentException("Not a class file");
    }
    constants = new int[u2(POOL_COUNT)];
    int pos = POOL_COUNT + 2;
    for (int i = 1; i < constants.length; i++) {
      int tag = source[pos++];
      constants[i] = pos;
      switch (tag) {
        case UTF8 -> pos += 2 + u2(pos);
        case 3, 4, 9, METHOD_REF, 11, NAME_AND_TYPE, 17, 18 -> pos += 4;
        case 5, 6 -> {
          pos += 8;
          i++; // long and double take two entries
        }
        case CLASS, 8, 16, 19, 20 -> pos += 2;
        case 15 -> pos += 3;
        default -> throw new IllegalArgumentException("Unknown constant " + tag);
      }
    }
    poolEnd = pos;
  }

  /**
   * Turns calls of the given methods into calls of static methods with the same effect on the
   * stack. All the instructions which call a method of a class have the same length, so only the
   * opcode and the index of the constant change.
   *
   * @return the changed class file, or null if the class refers to none of the methods
   */
  byte[] redirect(Map<MethodName, MethodName> replacements) {
    // index of the Methodref constant -> new index
    Map<Integer, Integer> indexes = new HashMap<>();
    ByteArrayOutputStream added = new ByteArrayOutputStream();
    int count = constants.length;
    for (int i = 1; i < constants.length; i++) {
      MethodName target = tagOf(i) == METHOD_REF ? findReplacement(i, replacements) : null;
      if (target != null) {
        count = addMethodRef(added, count, target);
        indexes.put(i, count - 1);
      }
    }
    if (indexes.isEmpty()) {
      return null;
    }
    if (count > MAX_POOL_COUNT) {
      throw new IllegalArgumentException("Too many constants: " + count);
    }

    byte[] result = new byte[source.length + added.size()];
    System.arraycopy(source, 0, result, 0, poolEnd);
    System.arraycopy(added.toByteArray(), 0, result, poolEnd, added.size());
    System.arraycopy(source, poolEnd, result, poolEnd + added.size(), source.length - poolEnd);
    setU2(result, POOL_COUNT, count);

    int offset = added.size();
    forEachCode(code -> redirect(code, indexes, result, offset));
    return result;
  }

  private MethodName findReplacement(int index, Map<MethodName, MethodName> replacements) {
    int pos = constants[index];
    int nameAndType = constants[u2(pos + 2)];
    return replacements.get(new MethodName(utf8(u2(constants[u2(pos)])), utf8(u2(nameAndType)),
        utf8(u2(nameAndType + 2))));
  }

  private static int addMethodRef(ByteArrayOutputStream target, int count, MethodName method) {
    DataOutputStream out = new DataOutputStream(target);
    try {
      for (String text : List.of(method.owner, method.name, method.descriptor)) {
        out.writeByte(UTF8);
        out.writeUTF(text);
      }
      out.writeByte(CLASS);
      out.writeShort(count);
      out.writeByte(NAME_AND_TYPE);
      out.writeShort(count + 1);
      out.writeShort(count + 2);
      out.writeByte(METHOD_REF);
      out.writeShort(count + 3);
      out.writeShort(count + 4);
    } catch (IOException e) {
      throw new IllegalArgumentException(e);
    }
    return count + 6;
  }

  private void redirect(int code, Map<Integer, Integer> indexes, byte[] result, int offset) {
    int start = code + 8; // behind max_stack, max_locals and code_length
    int end = start + s4(code + 4);
    int pos = start;
    while (pos < end) {
      int opcode = source[pos] & 0xFF;
      if (opcode >= INVOKEVIRTUAL && opcode <= INVOKESTATIC) {
        Integer index = indexes.get(u2(pos + 1));
        if (index != null) {
          result[pos + offset] = (byte) INVOKESTATIC;
          setU2(result, pos + offset + 1, index);
        }
      }
      int length = length(opcode, pos, start);
      if (length <= 0) {
        throw new IllegalArgumentException("Invalid instruction " + opcode);
      }
      pos += length;
    }
  }

  private int length(int opcode, int pos, int start) {
    int length = LENGTH[opcode];
    if (length > 0) {
      return length;
    }
    // the operands of both switches are aligned to 4 bytes, counted from the start of the method
    int operands = pos + 4 - (pos - start) % 4;
    return switch (opcode) {
      case TABLESWITCH -> operands - pos + 12 + 4 * (s4(operands + 8) - s4(operands + 4) + 1);
      case LOOKUPSWITCH -> operands - pos + 8 + 8 * s4(operands + 4);
      case WIDE -> (source[pos + 1] & 0xFF) == IINC ? 6 : 4;
      default -> throw new IllegalArgumentException("Unknown instruction " + opcode);
    };
  }

  /**
   * Removes the debug attribute {@code LocalVariableTypeTable} from all methods.
   *
   * @return the changed class file
   */
  byte[] removeLocalVariableTypeTables() {
    ByteArrayOutputStream result = new ByteArrayOutputStream(source.length);
    int[] copied = {0};
    forEachCode(code -> {
      int attributes = attributesOfCode(code);
      int count = u2(attributes);
      int removed = 0;
      ByteArrayOutputStream kept = new ByteArrayOutputStream();
      int pos = attributes + 2;
      for (int i = 0; i < count; i++) {
        int next = pos + 6 + s4(pos + 2);
        if ("LocalVariableTypeTable".equals(utf8(u2(pos)))) {
          removed += next - pos;
          count--;
          i--;
        } else {
          kept.write(source, pos, next - pos);
        }
        pos = next;
      }
      if (removed > 0) {
        int lengthField = code - 4;
        result.write(source, copied[0], lengthField - copied[0]);
        writeS4(result, s4(lengthField) - removed);
        result.write(source, code, attributes - code);
        result.write(count >> 8);
        result.write(count);
        result.writeBytes(kept.toByteArray());
        copied[0] = pos;
      }
    });
    result.write(source, copied[0], source.length - copied[0]);
    return result.toByteArray();
  }

  @FunctionalInterface
  private interface CodeVisitor {
    /** @param code position of the content of a Code attribute (max_stack) */
    void visit(int code);
  }

  private void forEachCode(CodeVisitor visitor) {
    int interfaces = poolEnd + 6; // behind access_flags, this_class and super_class
    int pos = interfaces + 2 + 2 * u2(interfaces);
    pos = skipMembers(pos, null);
    skipMembers(pos, visitor);
  }

  /** Passes a list of fields or methods, returns the position behind it. */
  private int skipMembers(int start, CodeVisitor visitor) {
    int pos = start + 2;
    for (int member = u2(start); member > 0; member--) {
      int attributes = u2(pos + 6);
      pos += 8;
      for (; attributes > 0; attributes--) {
        if (visitor != null && "Code".equals(utf8(u2(pos)))) {
          visitor.visit(pos + 6);
        }
        pos += 6 + s4(pos + 2);
      }
    }
    return pos;
  }

  private int attributesOfCode(int code) {
    int exceptions = code + 8 + s4(code + 4);
    return exceptions + 2 + 8 * u2(exceptions);
  }

  private int tagOf(int index) {
    return constants[index] == 0 ? 0 : source[constants[index] - 1];
  }

  /**
   * Names of methods and attributes to compare with are ASCII only, so the difference between UTF-8
   * and the variant used in class files does not matter.
   */
  private String utf8(int index) {
    int pos = constants[index];
    return new String(source, pos + 2, u2(pos), StandardCharsets.UTF_8);
  }

  private int u2(int pos) {
    return (source[pos] & 0xFF) << 8 | source[pos + 1] & 0xFF;
  }

  private int s4(int pos) {
    return u2(pos) << 16 | u2(pos + 2);
  }

  private static void setU2(byte[] target, int pos, int value) {
    target[pos] = (byte) (value >> 8);
    target[pos + 1] = (byte) value;
  }

  private static void writeS4(ByteArrayOutputStream target, int value) {
    target.write(value >> 24);
    target.write(value >> 16);
    target.write(value >> 8);
    target.write(value);
  }
}
