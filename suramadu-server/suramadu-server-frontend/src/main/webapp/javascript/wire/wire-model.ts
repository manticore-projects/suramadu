/*
 * Guesses values, texts and pixels from what the connection has seen before. The calculations are
 * in WebAssembly, see src/main/assembly/wire-model.ts; here are the connection to them and what
 * needs JavaScript. Twin of WireModel.java, which explains how it works: change them together.
 */
import { inflate } from './inflate';
import { WIRE_WASM } from './wire-wasm';

/** What a value is, which decides how to guess and how to write it. */
export const NUMBER = 0;
export const FLOAT = 1;
export const SYMBOL = 2;
export const REFERENCE = 3;
export const COLOR = 4;

const KEPT_TEXTS = 16;
const TEXT_WITH_ZERO = KEPT_TEXTS + 1;
const LONG_TEXT = KEPT_TEXTS + 2;
const MAX_TEXT = 4096;
const NO_BYTES = new Uint8Array(0);

const ATTACHED_TEXT = 3104;
const DICTIONARY_SIZE = 32768;
const MAX_ATTACHMENT = 1 << 26;

const convert = new DataView(new ArrayBuffer(4));

/** Same as Float.floatToRawIntBits(), without NaN. */
export function floatToBits(value: number): number {
    convert.setFloat32(0, value);
    return convert.getInt32(0);
}

export function bitsToFloat(bits: number): number {
    convert.setInt32(0, bits);
    return convert.getFloat32(0);
}

export function hash(a: number, b: number): number {
    return Math.imul(Math.imul(a, 0x2C1B3C6D) + b, 0x297A2D39) ^ (a >>> 13);
}

/** Pixels are ARGB. */
export interface IWirePicture {
    width: number;
    height: number;
    channels: number;
    pixels: Int32Array;
}

/** What the module exports. Pointers are offsets in its memory. */
interface IWasm {
    memory: WebAssembly.Memory;
    init: (writing: boolean, slotBits: number, tableBits: number, fields: number, maxValues: number) => void;
    start: (length: number) => number;
    begin: () => void;
    finish: (complete: boolean) => number;
    written: () => number;
    value: (field: number, value: number, kind: number, context: number) => number;
    guessNext: (value: number) => void;
    setColumn: (column: number) => void;
    check: () => void;
    text: (field: number, zeroEnded: boolean, length: number) => number;
    characters: () => number;
    image: (field: number) => number;
    imageWidth: WebAssembly.Global;
    imageHeight: WebAssembly.Global;
    imageChannels: WebAssembly.Global;
}

let compiled: WebAssembly.Module | null | undefined;

/** False where the page or the browser doesn't allow WebAssembly. Then Protobuf is used. */
export function isWireAvailable(): boolean {
    if (compiled === undefined) {
        compiled = null; // don't try again after an error
        try {
            const code = atob(WIRE_WASM.replace(/\s/g, ""));
            compiled = new WebAssembly.Module(Uint8Array.from(code, (c) => c.charCodeAt(0)));
        } catch (e) {
            console.warn("The wire format is not available", e);
        }
    }
    return compiled != null;
}

/** An instance has its own memory and serves one direction of one connection. */
export class WireModel {

    private readonly wasm: IWasm;
    /** Column of the drawing position: what is painted below each other is often alike. */
    protected column = 0;
    private knownColumn = 0;

    constructor(protected readonly writing: boolean, slotBits: number, tableBits: number, fields: number, maxValues: number) {
        if (!isWireAvailable()) {
            throw new Error("No WebAssembly");
        }
        this.wasm = new WebAssembly.Instance(compiled!, {}).exports as unknown as IWasm;
        this.wasm.init(writing, slotBits, tableBits, fields, maxValues);
    }

    private view(start: number, length: number): Uint8Array {
        return new Uint8Array(this.wasm.memory.buffer, start >>> 0, length);
    }

    /** A guess the caller has for the next value. */
    protected guessNext(value: number) {
        this.wasm.guessNext(value);
    }

    /**
     * Writes or reads one value.
     *
     * @param value ignored when reading
     * @param context anything else that tells something about it
     */
    protected value(field: number, value: number, kind: number, context: number = 0): number {
        if (this.column !== this.knownColumn) {
            this.knownColumn = this.column;
            this.wasm.setColumn(this.column);
        }
        return this.wasm.value(field, value, kind, context);
    }

    // ─── Text ───────────────────────────────────────────────────────────

    private readonly recentTexts: string[][] = [];
    private readonly encoder = new TextEncoder();
    private readonly decoder = new TextDecoder("utf-8", { ignoreBOM: true });

    protected text(field: number, value: string): string {
        const recent = this.recentTexts[field] || (this.recentTexts[field] = []);
        let bytes = NO_BYTES as Uint8Array;
        let form = 0;
        if (this.writing) {
            form = recent.indexOf(value) + 1;
            if (form === 0) {
                bytes = this.encoder.encode(value);
                if (bytes.indexOf(0) >= 0) {
                    form = TEXT_WITH_ZERO;
                }
                if (bytes.length > MAX_TEXT) {
                    form = LONG_TEXT;
                }
            }
        }
        form = this.value(field, form, SYMBOL);
        if (form > 0 && form <= recent.length) {
            const known = recent.splice(form - 1, 1)[0];
            recent.unshift(known);
            return known;
        }
        if (form === LONG_TEXT) {
            return this.decoder.decode(this.attachment(ATTACHED_TEXT, bytes));
        }
        if (form !== 0 && form !== TEXT_WITH_ZERO) {
            throw new Error("Damaged message");
        }
        const characters = this.wasm.characters();
        this.view(characters, bytes.length).set(bytes);
        const length = this.wasm.text(field, form === 0, bytes.length);
        const result = this.writing ? value : this.decoder.decode(this.view(characters, length));
        recent.unshift(result);
        if (recent.length > KEPT_TEXTS) {
            recent.pop();
        }
        return result;
    }

    // ─── Attachments ────────────────────────────────────────────────────

    /** Behind the message, the first one last. */
    private attachments: Uint8Array[] = [];
    private received = NO_BYTES as Uint8Array;
    private receivedEnd = 0;
    private dictionary = NO_BYTES as Uint8Array;

    protected start(message: Uint8Array) {
        this.received = message;
        this.receivedEnd = message.length;
        const target = this.wasm.start(message.length);
        this.view(target, message.length).set(message);
        this.wasm.begin();
    }

    protected finish(): Uint8Array {
        const parts = this.attachments.reverse();
        this.attachments = [];
        const length = this.wasm.finish(parts.length > 0);
        const result = new Uint8Array(parts.reduce((sum, part) => sum + part.length, length));
        result.set(this.view(this.wasm.written(), length));
        let end = length;
        for (const part of parts) {
            result.set(part, end);
            end += part.length;
        }
        return result;
    }

    /**
     * Four bits of the checksum at the end of a message. If the two sides have ever got out of step,
     * this or one of the next messages reveals it, instead of being read as plausible nonsense.
     */
    protected check() {
        this.wasm.check();
    }

    /** Large data that isn't worth guessing. The browser sends it as it is, the server deflated. */
    protected attachment(field: number, value: Uint8Array): Uint8Array {
        return this.unpack(field, value, NO_BYTES);
    }

    /** The end of the attachment before serves as dictionary, as such messages are similar. */
    protected plainAttachment(field: number): Uint8Array {
        const result = this.unpack(field, NO_BYTES, this.dictionary);
        this.dictionary = result.subarray(Math.max(0, result.length - DICTIONARY_SIZE));
        return result;
    }

    private unpack(field: number, value: Uint8Array, known: Uint8Array): Uint8Array {
        const deflated = this.value(field + 1, 0, SYMBOL) === 1;
        const size = this.value(field + 2, value.length, NUMBER);
        const length = deflated ? this.value(field + 3, 0, NUMBER) : size;
        if (this.writing) {
            this.attachments.push(value);
            return value;
        }
        if (length < 0 || length > this.receivedEnd || size < 0 || size > MAX_ATTACHMENT) {
            throw new Error("Damaged message");
        }
        this.receivedEnd -= length;
        const result = this.received.slice(this.receivedEnd, this.receivedEnd + length);
        return deflated ? inflate(result, size, known) : result;
    }

    // ─── Pictures ───────────────────────────────────────────────────────

    protected image(field: number): IWirePicture {
        const start = this.wasm.image(field) >>> 0;
        const width = this.wasm.imageWidth.value;
        const height = this.wasm.imageHeight.value;
        const pixels = new Int32Array(this.wasm.memory.buffer.slice(start, start + width * height * 4));
        return { width, height, channels: this.wasm.imageChannels.value, pixels };
    }
}
