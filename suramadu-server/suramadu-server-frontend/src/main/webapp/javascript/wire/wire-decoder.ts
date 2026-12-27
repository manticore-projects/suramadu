/*
 * Reads what the server sends, with the calculations in WebAssembly: see
 * src/main/assembly/wire-decoder.ts.
 */
import { FIELDS, WireCodec } from './wire-codec';
import { IWirePicture } from './wire-model';
import { WIRE_WASM } from './wire-wasm';

/** What the module exports. Pointers are offsets in its memory. */
interface IDecoder {
    memory: WebAssembly.Memory;
    init: (slotBits: number, tableBits: number, fields: number, maxValues: number) => void;
    start: (length: number) => number;
    begin: () => void;
    value: (field: number, kind: number, context: number) => number;
    number: (field: number, context: number) => number;
    guessNext: (value: number) => void;
    setColumn: (column: number) => void;
    check: () => void;
    text: (field: number, length: number) => number;
    outPtr: () => number;
    image: (field: number) => number;
    imageWidth: WebAssembly.Global;
    imageHeight: WebAssembly.Global;
    imageChannels: WebAssembly.Global;
}

class WireDecoder extends WireCodec {

    private readonly wasm: IDecoder;
    private knownColumn = 0;

    constructor(module: WebAssembly.Module) {
        super(false, WireCodec.toBrowser(), 4, 4, 0); // its own memory isn't used
        this.wasm = new WebAssembly.Instance(module, {}).exports as unknown as IDecoder;
        this.wasm.init(18, 15, FIELDS, 1 << 23);
    }

    private syncColumn() {
        if (this.column !== this.knownColumn) {
            this.knownColumn = this.column;
            this.wasm.setColumn(this.column);
        }
    }

    protected start(message: Uint8Array) {
        this.received = message;
        this.receivedEnd = message.length;
        const target = this.wasm.start(message.length);
        new Uint8Array(this.wasm.memory.buffer).set(message, target);
        this.wasm.begin();
    }

    protected check() {
        this.wasm.check();
    }

    protected guessNext(value: number) {
        this.wasm.guessNext(value);
    }

    protected value(field: number, _value: number, kind: number, context: number = 0): number {
        this.syncColumn();
        return this.wasm.value(field, kind, context);
    }

    protected number(field: number, _value: number, context: number): number {
        return this.wasm.number(field, context);
    }

    protected characters(field: number, _bytes: Uint8Array, length: number): Uint8Array {
        this.syncColumn();
        const count = this.wasm.text(field, length);
        const start = this.wasm.outPtr();
        return new Uint8Array(this.wasm.memory.buffer, start, count);
    }

    protected image(field: number): IWirePicture {
        this.syncColumn();
        const start = this.wasm.image(field) >>> 0;
        const width = this.wasm.imageWidth.value;
        const height = this.wasm.imageHeight.value;
        const pixels = new Int32Array(this.wasm.memory.buffer.slice(start, start + width * height * 4));
        return { width, height, channels: this.wasm.imageChannels.value, pixels };
    }
}

let compiled: WebAssembly.Module | null | undefined;

/** Returns null where the page or the browser doesn't allow WebAssembly. Then Protobuf is used. */
export function createWireDecoder(): WireCodec | null {
    try {
        if (compiled === undefined) {
            compiled = null; // don't try again after an error
            compiled = new WebAssembly.Module(Uint8Array.from(atob(WIRE_WASM.trim().replace(/\n/g, "")), (c) => c.charCodeAt(0)));
        }
        return compiled != null ? new WireDecoder(compiled) : null;
    } catch (e) {
        console.warn("The wire format is not available", e);
        return null;
    }
}
