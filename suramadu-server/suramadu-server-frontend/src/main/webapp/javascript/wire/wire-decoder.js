"use strict";
Object.defineProperty(exports, "__esModule", { value: true });
exports.createWireDecoder = createWireDecoder;
/*
 * Reads what the server sends, with the calculations in WebAssembly: see
 * src/main/assembly/wire-decoder.ts.
 */
const wire_codec_1 = require("./wire-codec");
const wire_wasm_1 = require("./wire-wasm");
class WireDecoder extends wire_codec_1.WireCodec {
    constructor(module) {
        super(false, wire_codec_1.WireCodec.toBrowser(), 4, 4, 0); // its own memory isn't used
        this.knownColumn = 0;
        this.wasm = new WebAssembly.Instance(module, {}).exports;
        this.wasm.init(18, 15, wire_codec_1.FIELDS, 1 << 23);
    }
    syncColumn() {
        if (this.column !== this.knownColumn) {
            this.knownColumn = this.column;
            this.wasm.setColumn(this.column);
        }
    }
    start(message) {
        this.received = message;
        this.receivedEnd = message.length;
        const target = this.wasm.start(message.length);
        new Uint8Array(this.wasm.memory.buffer).set(message, target);
        this.wasm.begin();
    }
    check() {
        this.wasm.check();
    }
    guessNext(value) {
        this.wasm.guessNext(value);
    }
    value(field, _value, kind, context = 0) {
        this.syncColumn();
        return this.wasm.value(field, kind, context);
    }
    number(field, _value, context) {
        return this.wasm.number(field, context);
    }
    characters(field, _bytes, length) {
        this.syncColumn();
        const count = this.wasm.text(field, length);
        const start = this.wasm.outPtr();
        return new Uint8Array(this.wasm.memory.buffer, start, count);
    }
    image(field) {
        this.syncColumn();
        const start = this.wasm.image(field) >>> 0;
        const width = this.wasm.imageWidth.value;
        const height = this.wasm.imageHeight.value;
        const pixels = new Int32Array(this.wasm.memory.buffer.slice(start, start + width * height * 4));
        return { width, height, channels: this.wasm.imageChannels.value, pixels };
    }
}
let compiled;
/** Returns null where the page or the browser doesn't allow WebAssembly. Then Protobuf is used. */
function createWireDecoder() {
    try {
        if (compiled === undefined) {
            compiled = null; // don't try again after an error
            compiled = new WebAssembly.Module(Uint8Array.from(atob(wire_wasm_1.WIRE_WASM.trim().replace(/\n/g, "")), (c) => c.charCodeAt(0)));
        }
        return compiled != null ? new WireDecoder(compiled) : null;
    }
    catch (e) {
        console.warn("The wire format is not available", e);
        return null;
    }
}
