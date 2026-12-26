package org.webswing.server.common.util;

import java.lang.invoke.MethodType;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class ReflectionUtil {

  /** Primitive types to which a value of the key type can be widened. */
  private static final Map<Class<?>, Set<Class<?>>> WIDENING =
      Map.of(byte.class, Set.of(short.class, int.class, long.class, float.class, double.class),
          short.class, Set.of(int.class, long.class, float.class, double.class), char.class,
          Set.of(int.class, long.class, float.class, double.class), int.class,
          Set.of(long.class, float.class, double.class), long.class,
          Set.of(float.class, double.class), float.class, Set.of(double.class));

  private ReflectionUtil() {}

  /**
   * Tells if a value of one type can be assigned to a variable of another one, including boxing,
   * unboxing and the widening of primitive types.
   *
   * @param type the type of the value, null for the value null
   */
  public static boolean isAssignable(Class<?> type, Class<?> target) {
    if (target == null) {
      return false;
    }
    if (type == null) {
      return !target.isPrimitive();
    }
    if (type == void.class || target == void.class) {
      return type == target;
    }
    MethodType from = MethodType.methodType(type);
    Class<?> source = target.isPrimitive() ? from.unwrap().returnType() : from.wrap().returnType();
    return target.isAssignableFrom(source)
        || WIDENING.getOrDefault(source, Set.of()).contains(target);
  }

  /** Returns all superclasses followed by all interfaces of a class, the nearest ones first. */
  public static List<Class<?>> getSuperTypes(Class<?> type) {
    Set<Class<?>> interfaces = new LinkedHashSet<>();
    List<Class<?>> result = new ArrayList<>();
    for (Class<?> c = type; c != null; c = c.getSuperclass()) {
      if (c != type) {
        result.add(c);
      }
      addInterfaces(c, interfaces);
    }
    result.addAll(interfaces);
    return result;
  }

  /**
   * Returns a getter followed by the public methods which it overrides or implements: per class
   * first the ones of its interfaces, then the superclass.
   */
  public static Set<Method> getOverrideHierarchy(Method getter) {
    Set<Class<?>> types = new LinkedHashSet<>();
    for (Class<?> c = getter.getDeclaringClass(); c != null; c = c.getSuperclass()) {
      types.add(c);
      addInterfaces(c, types);
    }
    types.remove(getter.getDeclaringClass());

    Set<Method> result = new LinkedHashSet<>();
    result.add(getter);
    for (Class<?> c : types) {
      try {
        Method method = c.getMethod(getter.getName(), getter.getParameterTypes());
        if (Modifier.isPublic(method.getDeclaringClass().getModifiers())) {
          result.add(method);
        }
      } catch (NoSuchMethodException e) {
        // not declared there
      }
    }
    return result;
  }

  private static void addInterfaces(Class<?> type, Set<Class<?>> target) {
    for (Class<?> i : type.getInterfaces()) {
      if (target.add(i)) {
        addInterfaces(i, target);
      }
    }
  }
}
