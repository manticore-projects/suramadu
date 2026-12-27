package org.webswing.directdraw.proto;

/**
 * What the browser has to do. The number on the wire is the position in this list, which has to be
 * the same as in {@code directdraw.proto}.
 */
public enum InstructionProto {
  DRAW, FILL, DRAW_IMAGE, DRAW_WEBIMAGE, DRAW_STRING, COPY_AREA, GRAPHICS_DISPOSE, GRAPHICS_SWITCH, GRAPHICS_CREATE, TRANSFORM, SET_PAINT, SET_FONT, SET_STROKE, SET_COMPOSITE, DRAW_GLYPH_LIST
}
