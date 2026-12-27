package org.webswing.directdraw.util;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A font as it is sent to the browser: WOFF2 where available, the TrueType file otherwise.
 *
 * <p>
 * Java can't read WOFF2 and can't create it either, so the TrueType font always stays the original
 * and a WOFF2 file is only an optional, smaller copy next to it: {@code Roboto-Regular.ttf} and
 * {@code Roboto-Regular.woff2}.
 */
public record FontData(String hash,byte[]bytes){

/** Font file or registry key to hash, so that a cached font isn't read again and again. */
private static final Map<String,String>HASHES=new ConcurrentHashMap<>();

/** @return the hash if this font has been loaded before, or null */
public static String knownHash(String file){return HASHES.get(file);}

/**
 * @param file font file or {@link WebFontRegistry} key
 */
public static FontData load(String file)throws IOException{byte[]bytes;if(WebFontRegistry.isKey(file)){bytes=WebFontRegistry.data(file);if(bytes==null){throw new IOException("Font is not registered: "+file);}}else{Path original=new File(file).toPath();bytes=readWoff2(original);if(bytes==null){bytes=Files.readAllBytes(original);}}FontData result=new FontData(sha256(bytes),bytes);HASHES.put(file,result.hash());return result;}

private static byte[]readWoff2(Path original)throws IOException{String name=original.getFileName().toString();int dot=name.lastIndexOf('.');Path woff2=original.resolveSibling((dot<0?name:name.substring(0,dot))+".woff2");if(!Files.isReadable(woff2)){return null;}byte[]bytes=Files.readAllBytes(woff2);if(!isWoff2(bytes)){System.err.println("FontData: "+woff2+" is not a WOFF2 font; using "+original);return null;}return bytes;}

static boolean isWoff2(byte[]bytes){return bytes!=null&&bytes.length>48&&bytes[0]=='w'&&bytes[1]=='O'&&bytes[2]=='F'&&bytes[3]=='2';}

private static String sha256(byte[]bytes){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}catch(NoSuchAlgorithmException e){throw new IllegalStateException("SHA-256 not available",e); // mandatory
                                                                                                                                                                                                                                 // in
                                                                                                                                                                                                                                 // every
                                                                                                                                                                                                                                 // JDK
}}}
