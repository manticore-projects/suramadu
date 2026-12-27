"use strict";
Object.defineProperty(exports, "__esModule", { value: true });
exports.WireModel = exports.COLOR = exports.REFERENCE = exports.SYMBOL = exports.FLOAT = exports.NUMBER = void 0;
exports.floatToBits = floatToBits;
exports.bitsToFloat = bitsToFloat;
/*
 * Guesses values, texts and pixels from what the connection has seen before. Twin of
 * WireModel.java, which explains how it works: keep both in the same order and change them together.
 */
const wire_coder_1 = require("./wire-coder");
const inflate_1 = require("./inflate");
/** What a value is, which decides how to guess and how to write it. */
exports.NUMBER = 0;
exports.FLOAT = 1;
exports.SYMBOL = 2;
exports.REFERENCE = 3;
exports.COLOR = 4;
const SELECTORS = 320;
const MIN_MATCH = 4;
const MAX_GUESSES = 16;
const BUCKET = 4;
const KEPT_TEXTS = 16;
const TEXT_WITH_ZERO = KEPT_TEXTS + 1;
const LONG_TEXT = KEPT_TEXTS + 2;
const MAX_TEXT = 4096;
const NO_BYTES = new Uint8Array(0);
const ATTACHED_TEXT = 3104;
const MAX_ATTACHMENT = 1 << 26;
const TEXT_SIZE = 1 << 16;
const TEXT_TABLE = 1 << 14;
const MAX_TEXT_MATCH = 24;
const COLUMNS = 1 << 12;
const COLOR_TABLE = 1 << 16;
const MAX_KEPT_PIXELS = 1 << 20;
const LONG_RUN = 16;
const LONG_HASH_FACTOR = (0x2F0B4C47 << 4) | 0;
const convert = new DataView(new ArrayBuffer(4));
/** Same as Float.floatToRawIntBits(), without NaN. */
function floatToBits(value) {
    convert.setFloat32(0, value);
    return convert.getInt32(0);
}
function bitsToFloat(bits) {
    convert.setInt32(0, bits);
    return convert.getFloat32(0);
}
function toByte(value) {
    return (value << 24) >> 24;
}
function kindOf(c) {
    return c >= 48 && c <= 57 ? 1 : c === 44 || c === 46 || c === 45 || c === 32 ? 2 : c === 0 ? 0 : 3;
}
function isFraction(a, scale) {
    const scaled = Math.fround(a * scale);
    return Number.isInteger(scaled) && Math.abs(scaled) < 4e6 && floatToBits(scaled / scale) === floatToBits(a);
}
class WireModel extends wire_coder_1.WireCoder {
    constructor(writing, slotBits, tableBits, fields, maxValues) {
        super(writing, slotBits, SELECTORS, fields);
        this.maxValues = maxValues;
        this.historyEnd = 1;
        this.match = 0;
        this.matchLength = 0;
        this.misses = 0;
        this.longHash = 0;
        this.previous1 = 0;
        this.previous2 = 0;
        this.previous3 = 0;
        this.previous4 = 0;
        this.guesses = new Int32Array(MAX_GUESSES);
        this.guessKind = new Int32Array(MAX_GUESSES);
        this.guessCount = 0;
        /** Column of the drawing position: what is painted below each other is often alike. */
        this.column = 0;
        /** A guess the caller has for the next value. */
        this.extraGuess = 0;
        this.hasExtraGuess = false;
        /** Values in this message; the limit stops a damaged one. */
        this.valueCount = 0;
        /** Over everything since the connection was opened. */
        this.checksum = 0;
        // ─── Text ───────────────────────────────────────────────────────────
        this.textBuffer = new Uint8Array(TEXT_SIZE);
        this.textEnd = 8;
        this.textTable = new Int32Array(TEXT_TABLE);
        this.textMatch = 0;
        this.textMatchLength = 0;
        this.recentTexts = [];
        this.columnTexts = [];
        this.encoder = new TextEncoder();
        this.decoder = new TextDecoder("utf-8", { ignoreBOM: true });
        // ─── Attachments ────────────────────────────────────────────────────
        /** Behind the message, the first one last. */
        this.attachments = [];
        this.received = NO_BYTES;
        this.receivedEnd = 0;
        // ─── Pictures ───────────────────────────────────────────────────────
        /** Colour that followed the same neighbours. */
        this.colorTable = null;
        /** Latest first. An animation repeats most pixels of the picture before. */
        this.recentImages = [];
        // the neighbours of the current pixel
        this.west = 0;
        this.north = 0;
        this.northWest = 0;
        this.northEast = 0;
        this.earlier = 0;
        this.colorIndex = 0;
        const size = 1 << tableBits;
        this.history = new Int32Array(size);
        this.historyField = new Int32Array(size);
        this.historyMask = size - 1;
        this.longSequence = new Int32Array(size);
        this.shortSequence = new Int32Array(size);
        this.followers = new Int32Array(size);
        this.longFollowers = new Int32Array(size);
        this.tableMask = this.historyMask;
        this.buckets = new Int32Array(BUCKET << (tableBits - 3));
        this.bucketMask = (1 << (tableBits - 3)) - 1;
        this.last = new Int32Array(fields);
        this.beforeLast = new Int32Array(fields);
        this.fieldHits = new Int32Array(fields);
    }
    // ─── Values ─────────────────────────────────────────────────────────
    guessNext(value) {
        this.extraGuess = value;
        this.hasExtraGuess = true;
    }
    guess(value, kind) {
        const { guesses, guessCount } = this;
        for (let i = 0; i < guessCount; i++) {
            if (guesses[i] === value) {
                return;
            }
        }
        guesses[guessCount] = value;
        this.guessKind[this.guessCount++] = kind;
    }
    /**
     * Writes or reads one value, a signed 32 bit integer.
     *
     * @param field where it belongs to
     * @param value when writing; ignored when reading
     * @param context anything else that tells something about it
     */
    value(field, value, kind, context = 0) {
        if (++this.valueCount > this.maxValues) {
            throw new Error("Message is too long");
        }
        const { history, historyField, historyMask, tableMask, followers, longFollowers, buckets } = this;
        this.weightField = field;
        const l1 = this.last[field];
        const l2 = this.beforeLast[field];
        // the same sequence of values earlier in this connection
        const longIndex = ((0, wire_coder_1.hash)(this.longHash, field) >>> 7) & tableMask;
        const shortIndex = ((0, wire_coder_1.hash3)((0, wire_coder_1.hash3)(this.previous1, this.previous2, this.previous3), this.previous4, field) >>> 7) & tableMask;
        if (this.matchLength < MIN_MATCH) {
            const p = this.longSequence[longIndex];
            if (p > 0 && historyField[p] === field && p !== this.match) {
                this.match = p;
                this.matchLength = MIN_MATCH;
                this.misses = 0;
            }
        }
        const near = this.shortSequence[shortIndex];
        const matching = this.match > 0 && historyField[this.match] === field && this.match !== this.historyEnd;
        const followerIndex = ((0, wire_coder_1.hash3)(field, l1, 1) >>> 5) & tableMask;
        const longFollowerIndex = ((0, wire_coder_1.hash)((0, wire_coder_1.hash3)(field, l1, l2), this.previous1) >>> 5) & tableMask;
        const sequenceIndex = ((0, wire_coder_1.hash)((0, wire_coder_1.hash3)(field, this.previous1, this.previous2), 7) >>> 5) & tableMask;
        const place = kind === exports.REFERENCE || kind === exports.FLOAT ? this.column : this.previous2;
        const bucket = (((0, wire_coder_1.hash3)(field, place, 3) >>> 6) & this.bucketMask) * BUCKET;
        this.guessCount = 0;
        if (matching) {
            this.guess(history[this.match], 0);
        }
        if (near > 0 && historyField[near] === field) {
            this.guess(history[near], 7);
        }
        this.guess(longFollowers[longFollowerIndex], 1);
        this.guess(followers[sequenceIndex], 2);
        this.guess(followers[followerIndex], 3);
        this.guess(l1, 4);
        if (kind === exports.NUMBER) {
            this.guess((l1 + (l1 - l2)) | 0, 5);
        }
        else if (kind === exports.FLOAT) {
            const next = Math.fround(Math.fround(bitsToFloat(l1) * 2) - bitsToFloat(l2));
            if (next === next) {
                this.guess(floatToBits(next), 5);
            }
        }
        if (this.hasExtraGuess) {
            this.hasExtraGuess = false;
            this.guess(this.extraGuess, 6);
        }
        const fromBucket = kind === exports.REFERENCE ? BUCKET : kind === exports.FLOAT ? 1 : 2;
        for (let i = 0; i < fromBucket; i++) {
            if (buckets[bucket + i] !== 0) {
                this.guess(buckets[bucket + i], 8 + i);
            }
        }
        const length = matching ? Math.min(this.matchLength, 15) : 0;
        const fieldHistory = this.fieldHits[field];
        const { guesses, guessKind, guessCount } = this;
        let result = value;
        let hit = false;
        for (let i = 0; i < guessCount && !hit; i++) {
            const k = guessKind[i];
            const g = guesses[i];
            const fieldGuess = (0, wire_coder_1.hash)(field, g);
            this.context((0, wire_coder_1.hash3)((0, wire_coder_1.hash)(field, context), k, length + 1000));
            this.context((0, wire_coder_1.hash3)((0, wire_coder_1.hash)(field, fieldHistory & 255), k, i + 300));
            this.context((0, wire_coder_1.hash3)(fieldGuess, k, i + 500));
            this.context((0, wire_coder_1.hash3)(fieldGuess, this.previous1, i + 800));
            this.context((0, wire_coder_1.hash3)(field, guessCount, i + 900));
            this.context((0, wire_coder_1.hash3)(bucket, k, i + 600));
            if (this.bit(g === value ? 1 : 0, 64 + k * 16 + length) === 1) {
                hit = true;
                result = g;
                this.fieldHits[field] = (fieldHistory << 3) | (i === 0 ? 1 : i === 1 ? 2 : 3);
            }
        }
        if (!hit) {
            result = this.surprise(field, value, kind, l1, context, fieldHistory);
            this.fieldHits[field] = fieldHistory << 3;
        }
        // remember it
        if (matching) {
            if (history[this.match] === result) {
                this.matchLength++;
                this.misses = 0;
            }
            else {
                this.matchLength = 0;
                if (++this.misses > 16) {
                    this.match = 0;
                }
            }
        }
        if (this.match > 0) {
            this.match = (this.match + 1) & historyMask;
        }
        let j = 0;
        while (j < BUCKET - 1 && buckets[bucket + j] !== result) {
            j++;
        }
        for (; j > 0; j--) {
            buckets[bucket + j] = buckets[bucket + j - 1];
        }
        buckets[bucket] = result;
        history[this.historyEnd] = result;
        historyField[this.historyEnd] = field;
        this.shortSequence[shortIndex] = this.historyEnd;
        this.longSequence[longIndex] = this.historyEnd;
        this.longHash = Math.imul((this.longHash + (0, wire_coder_1.hash3)(result, field, 1)) | 0, LONG_HASH_FACTOR);
        this.historyEnd = (this.historyEnd + 1) & historyMask;
        if (this.historyEnd === 0) {
            this.historyEnd = 1;
        }
        followers[followerIndex] = result;
        longFollowers[longFollowerIndex] = result;
        followers[sequenceIndex] = result;
        this.beforeLast[field] = l1;
        this.last[field] = result;
        this.previous4 = this.previous3;
        this.previous3 = this.previous2;
        this.previous2 = this.previous1;
        this.previous1 = (0, wire_coder_1.hash)(result, field);
        this.checksum = (0, wire_coder_1.hash)(this.checksum, result);
        return result;
    }
    /** No guess was right. */
    surprise(field, value, kind, before, context, fieldHistory) {
        switch (kind) {
            case exports.FLOAT:
                return this.surprisingFloat(field, value, before, context, fieldHistory);
            case exports.COLOR:
                return this.surprisingColor(field, value, before);
            case exports.SYMBOL:
                return this.number(field, value, context);
            default:
                return (before + this.number(field, (value - before) | 0, context)) | 0;
        }
    }
    /** A signed number: how many bits it has, then the bits; the upper ones can be guessed. */
    number(field, value, context) {
        const zigzag = (value << 1) ^ (value >> 31);
        let bits = 32 - Math.clz32(zigzag);
        let k = 1;
        for (let i = 5; i >= 0; i--) {
            this.context((0, wire_coder_1.hash3)(field, k, 5000));
            this.context((0, wire_coder_1.hash3)((0, wire_coder_1.hash)(field, context), k, 6000));
            this.context((0, wire_coder_1.hash)(k, 7000));
            k = (k << 1) | this.bit((bits >> i) & 1, 1 + i);
        }
        bits = k & 63;
        if (bits > 32) {
            throw new Error("Damaged message");
        }
        if (bits <= 1) {
            return bits === 0 ? 0 : -1;
        }
        let result = 1;
        for (let i = bits - 2; i >= 0; i--) {
            let b = (zigzag >>> i) & 1;
            const depth = bits - 2 - i;
            if (depth < 4 || i === 0) {
                this.context((0, wire_coder_1.hash3)((0, wire_coder_1.hash)(field, bits), i, depth < 4 ? result : 77));
                this.context((0, wire_coder_1.hash3)(bits, i * 64 + 8000, depth < 3 ? result : 78));
                b = this.bit(b, 10 + Math.min(depth, 5) + (i === 0 ? 8 : 0));
            }
            else {
                b = this.plainBit(b);
            }
            result = (result << 1) | b;
        }
        return (result >>> 1) ^ -(result & 1);
    }
    surprisingFloat(field, value, before, context, fieldHistory) {
        const a = bitsToFloat(value);
        let form = !this.writing ? 0 : isFraction(a, 1) ? 0 : isFraction(a, 64) ? 1 : isFraction(a, 1000) ? 3 : 2;
        this.context((0, wire_coder_1.hash)(field, 9001));
        this.context((0, wire_coder_1.hash3)(field, fieldHistory & 63, 9002));
        if (this.bit(form === 0 ? 1 : 0, 30) === 1) {
            form = 0;
        }
        else {
            this.context((0, wire_coder_1.hash)(field, 9003));
            this.context(9004);
            if (this.bit(form === 1 ? 1 : 0, 31) === 1) {
                form = 1;
            }
            else {
                this.context((0, wire_coder_1.hash)(field, 9005));
                this.context(9006);
                form = this.bit(form === 3 ? 1 : 0, 31) === 1 ? 3 : 2;
            }
        }
        if (form === 2) {
            let result = 1;
            for (let i = 31; i >= 0; i--) {
                let b = (value >>> i) & 1;
                if (i >= 15) {
                    this.context((0, wire_coder_1.hash3)(field, result, 9100));
                    this.context((0, wire_coder_1.hash)(result, 9101));
                    b = this.bit(b, 32);
                }
                else {
                    b = this.plainBit(b);
                }
                result = (result << 1) | b;
            }
            return result;
        }
        const scale = form === 0 ? 1 : form === 1 ? 64 : 1000;
        const near = Math.max(-1e6, Math.min(1e6, bitsToFloat(before)));
        const base = Math.floor(near * scale + 0.5) | 0;
        const scaled = (base + this.number(form === 0 ? field : field + 5000 + form, this.writing ? (Math.fround(a * scale) - base) | 0 : 0, context)) | 0;
        return floatToBits(scaled / scale);
    }
    /** Red first; the others change similarly. */
    surprisingColor(field, value, before) {
        let result = 0;
        let change = 0;
        for (let i = 0; i < 4; i++) {
            const shift = i === 0 ? 16 : i === 1 ? 24 : i === 2 ? 8 : 0;
            const old = (before >>> shift) & 255;
            const base = i === 0 || i === 3 ? old : old + change;
            let difference = toByte(((value >>> shift) & 255) - base);
            this.context((0, wire_coder_1.hash3)(i, Math.max(-9, Math.min(9, change)), 9300));
            this.context((0, wire_coder_1.hash3)(field, i, 9301));
            if (this.bit(difference !== 0 ? 1 : 0, 33) === 1) {
                const bits = difference & 255;
                let r = 1;
                for (let b = 7; b >= 0; b--) {
                    this.context((0, wire_coder_1.hash3)(r, i, 9400));
                    this.context((0, wire_coder_1.hash)(r, 9401));
                    r = (r << 1) | this.bit((bits >> b) & 1, 34);
                }
                difference = toByte(r);
            }
            else {
                difference = 0;
            }
            const channel = (base + difference) & 255;
            if (i < 3) {
                change = toByte(channel - old);
            }
            result |= channel << shift;
        }
        return result;
    }
    text(field, value) {
        const recent = this.recentTexts[field] || (this.recentTexts[field] = []);
        let bytes = NO_BYTES;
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
        form = this.value(field, form, exports.SYMBOL);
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
        const length = form === 0 ? -1 : this.number(field, bytes.length, 1);
        if (length > MAX_TEXT) {
            throw new Error("Damaged message");
        }
        const c = ((0, wire_coder_1.hash)(this.column, field) >>> 6) & (COLUMNS - 1);
        const above = this.columnTexts[c] || NO_BYTES;
        const read = new wire_coder_1.WireBuffer();
        this.weightField = field;
        this.textBuffer[this.textEnd++ & (TEXT_SIZE - 1)] = 0;
        this.textMatchLength = 0;
        for (let i = 0; length < 0 || i < length; i++) {
            const b = this.character(field, i < bytes.length ? bytes[i] : 0, i, above);
            if (b === 0 && length < 0) {
                break;
            }
            if (i > MAX_TEXT) {
                throw new Error("Text is too long");
            }
            read.write(b);
        }
        const all = read.toBytes();
        this.columnTexts[c] = all;
        const result = this.writing ? value : this.decoder.decode(all);
        recent.unshift(result);
        if (recent.length > KEPT_TEXTS) {
            recent.pop();
        }
        return result;
    }
    textAt(position) {
        return this.textBuffer[position & (TEXT_SIZE - 1)];
    }
    character(field, value, index, above) {
        const c1 = this.textAt(this.textEnd - 1);
        const c2 = this.textAt(this.textEnd - 2);
        const c3 = this.textAt(this.textEnd - 3);
        const c4 = this.textAt(this.textEnd - 4);
        const c5 = this.textAt(this.textEnd - 5);
        const order3 = (0, wire_coder_1.hash3)(c1, c2, c3);
        const entry = ((0, wire_coder_1.hash3)(order3, c4, c5) >>> 4) & (TEXT_TABLE - 1);
        if (this.textMatchLength === 0) {
            this.textMatch = this.textTable[entry];
            if (this.textMatch > 0) {
                while (this.textMatchLength < MAX_TEXT_MATCH
                    && this.textAt(this.textMatch - 1 - this.textMatchLength) === this.textAt(this.textEnd - 1 - this.textMatchLength)) {
                    this.textMatchLength++;
                }
            }
        }
        const matchLength = this.textMatchLength;
        const expected = matchLength > 0 ? this.textAt(this.textMatch) : -1;
        const above1 = index < above.length ? above[index] : 0;
        const above2 = index + 1 < above.length ? above[index + 1] : 0;
        const shape = kindOf(c1) * 64 + kindOf(c2) * 16 + kindOf(c3) * 4 + kindOf(c4);
        let r = 1;
        for (let i = 7; i >= 0; i--) {
            this.context((0, wire_coder_1.hash)((0, wire_coder_1.hash3)(r, 1, field), this.column));
            this.context((0, wire_coder_1.hash)((0, wire_coder_1.hash)(r, 2), c1));
            this.context((0, wire_coder_1.hash3)((0, wire_coder_1.hash)(r, 3), c1, c2));
            this.context((0, wire_coder_1.hash)((0, wire_coder_1.hash)(r, 4), order3));
            this.context((0, wire_coder_1.hash3)((0, wire_coder_1.hash)(r, 5), order3, (0, wire_coder_1.hash)(c4, field)));
            this.context((0, wire_coder_1.hash3)((0, wire_coder_1.hash3)(r, 6, this.column), shape, Math.min(index, 3)));
            this.context((0, wire_coder_1.hash3)((0, wire_coder_1.hash3)(r, 7, above1), above2, kindOf(c1)));
            this.context((0, wire_coder_1.hash3)((0, wire_coder_1.hash3)(r, 8, above1), c1, c2));
            const e = expected >= 0 && (expected | 256) >> (i + 1) === r ? ((expected >> i) & 1) * 2 + 1 : 0;
            this.context((0, wire_coder_1.hash3)(e * 32 + matchLength, 9, e === 0 ? r : 0));
            r = (r << 1) | this.bit((value >> i) & 1, 40 + (e === 0 ? 0 : 1 + ((matchLength / 5) | 0)));
        }
        const result = r & 255;
        this.checksum = (0, wire_coder_1.hash)(this.checksum, result);
        this.textTable[entry] = this.textEnd;
        this.textBuffer[this.textEnd++ & (TEXT_SIZE - 1)] = result;
        if (matchLength > 0) {
            if (expected === result) {
                this.textMatchLength = Math.min(matchLength + 1, MAX_TEXT_MATCH);
                this.textMatch++;
            }
            else {
                this.textMatchLength = 0;
            }
        }
        return result;
    }
    finish() {
        if (this.attachments.length === 0) {
            return this.finishWriting(false).toTrimmedBytes();
        }
        const out = this.finishWriting(true);
        for (let i = this.attachments.length - 1; i >= 0; i--) {
            out.writeAll(this.attachments[i]);
        }
        this.attachments = [];
        return out.toBytes();
    }
    start(message) {
        this.valueCount = 0;
        if (message == null) {
            this.startWriting();
        }
        else {
            this.received = message;
            this.receivedEnd = message.length;
            this.startReading(message);
        }
    }
    /**
     * Four bits of the checksum at the end of a message. If the two sides have ever got out of step,
     * this or one of the next messages reveals it, instead of being read as plausible nonsense.
     */
    check() {
        for (let i = 28; i < 32; i++) {
            const expected = (this.checksum >>> i) & 1;
            if (this.plainBit(expected) !== expected) {
                throw new Error("Damaged message");
            }
        }
    }
    /** Large data that isn't worth guessing. The browser sends it as it is, the server deflated. */
    attachment(field, value) {
        const deflated = this.value(field + 1, 0, exports.SYMBOL) === 1;
        const size = this.value(field + 2, value.length, exports.NUMBER);
        const length = deflated ? this.value(field + 3, 0, exports.NUMBER) : size;
        if (this.writing) {
            this.attachments.push(value);
            return value;
        }
        if (length < 0 || length > this.receivedEnd || size < 0 || size > MAX_ATTACHMENT) {
            throw new Error("Damaged message");
        }
        this.receivedEnd -= length;
        const result = this.received.slice(this.receivedEnd, this.receivedEnd + length);
        return deflated ? (0, inflate_1.inflate)(result, size) : result;
    }
    expectedPixel(pixels, old, width, i) {
        const x = i % width;
        this.north = i >= width ? pixels[i - width] : x > 0 ? pixels[i - 1] : 0;
        this.west = x > 0 ? pixels[i - 1] : this.north;
        this.northWest = i >= width && x > 0 ? pixels[i - width - 1] : this.north;
        this.northEast = i >= width && x < width - 1 ? pixels[i - width + 1] : this.north;
        this.earlier = old != null ? old[i] : this.north;
        this.colorIndex = ((0, wire_coder_1.hash3)((0, wire_coder_1.hash3)(this.west, this.north, this.northEast), this.northWest, this.earlier) >>> 6) & (COLOR_TABLE - 1);
        const color = this.colorTable[this.colorIndex];
        return color !== 0 ? color : old != null ? this.earlier : this.west;
    }
    image(field, value) {
        const image = value != null ? value : { width: 0, height: 0, channels: 0, pixels: new Int32Array(0) };
        image.width = this.value(field, image.width, exports.NUMBER);
        image.height = this.value(field + 1, image.height, exports.NUMBER);
        image.channels = this.value(field + 2, image.channels, exports.SYMBOL);
        const width = image.width;
        const n = width * image.height;
        if (width <= 0 || image.height <= 0 || n > 1 << 22) {
            throw new Error("Damaged message");
        }
        if (!this.writing) {
            image.pixels = new Int32Array(n);
        }
        if (this.colorTable == null) {
            this.colorTable = new Int32Array(COLOR_TABLE);
        }
        const { recentImages, colorTable, guesses, guessKind } = this;
        const pixels = image.pixels;
        let old = null;
        for (let i = 0; i < recentImages.length && old == null; i++) {
            const r = recentImages[i];
            if (r.width === width && r.height === image.height) {
                old = r.pixels;
                recentImages.splice(i, 1);
            }
        }
        this.weightField = field;
        let hitHistory = 0;
        let run = 0;
        let afterRun = false;
        for (let i = 0; i < n; i++) {
            if (run >= LONG_RUN) {
                let length = 0;
                if (this.writing) {
                    while (i + length < n && pixels[i + length] === this.expectedPixel(pixels, old, width, i + length)) {
                        length++;
                    }
                }
                length = this.runLength(length);
                if (length > n - i) {
                    throw new Error("Damaged message");
                }
                for (const stop = i + length; i < stop; i++) {
                    pixels[i] = this.expectedPixel(pixels, old, width, i);
                }
                run = 0;
                hitHistory = 0xFFFF;
                if (i === n) {
                    break;
                }
                afterRun = true;
            }
            const expected = this.expectedPixel(pixels, old, width, i);
            const { west, north, northWest, northEast, earlier } = this;
            const same = (west === north ? 1 : 0) | (north === northWest ? 2 : 0) | (north === northEast ? 4 : 0)
                | (west === northWest ? 8 : 0) | (earlier === north ? 16 : 0) | (earlier === west ? 32 : 0);
            this.guessCount = 0;
            this.guess(expected, 0);
            this.guess(west, 1);
            this.guess(north, 2);
            this.guess(earlier, 3);
            this.guess(northEast, 4);
            this.guess(northWest, 5);
            let pixel = pixels[i];
            let hit = false;
            for (let j = afterRun ? 1 : 0; j < this.guessCount && !hit; j++) {
                const k = guessKind[j];
                const g = guesses[j];
                this.context((0, wire_coder_1.hash3)(same, k, 9500));
                this.context((0, wire_coder_1.hash3)(hitHistory & 255, k, 9501));
                this.context((0, wire_coder_1.hash3)(g, k, 9502));
                this.context(j === 0 ? (0, wire_coder_1.hash)(this.colorIndex, 9503) : (0, wire_coder_1.hash3)(g, west, 9504 + k));
                if (this.bit(pixel === g ? 1 : 0, 36 + Math.min(j, 3)) === 1) {
                    hit = true;
                    pixel = g;
                    run = j === 0 ? run + 1 : 0;
                    hitHistory = (hitHistory << 2) | (j === 0 ? 3 : 1);
                }
            }
            if (!hit) {
                pixel = this.surprisingPixel(pixel);
                run = 0;
                hitHistory <<= 2;
            }
            afterRun = false;
            this.checksum = (0, wire_coder_1.hash)(this.checksum, pixel);
            pixels[i] = pixel;
            colorTable[this.colorIndex] = pixel;
        }
        recentImages.unshift(image);
        let kept = 0;
        for (let i = 0; i < recentImages.length; i++) {
            kept += recentImages[i].pixels.length;
            if (kept > MAX_KEPT_PIXELS || i >= 32) {
                recentImages.length = i;
            }
        }
        return image;
    }
    runLength(value) {
        const v = value + 1;
        const bits = 32 - Math.clz32(v);
        let n = 1;
        while (true) {
            this.context((0, wire_coder_1.hash)(n - 1, 9600));
            if (this.bit(n < bits ? 1 : 0, 25) === 0) {
                break;
            }
            if (++n > 24) {
                throw new Error("Damaged message");
            }
        }
        let r = 1;
        for (let i = n - 2; i >= 0; i--) {
            this.context((0, wire_coder_1.hash3)((0, wire_coder_1.hash)(n, i), n - 2 - i < 3 ? r : 0, 9601));
            r = (r << 1) | this.bit((v >> i) & 1, 26);
        }
        return r - 1;
    }
    /** Difference to what the neighbours suggest: alpha, green, red, blue. */
    surprisingPixel(value) {
        let result = 0;
        let greenChange = 0;
        let magnitude = 0;
        for (let s = 0; s < 4; s++) {
            const shift = s === 0 ? 24 : s === 1 ? 8 : s === 2 ? 16 : 0;
            const a = (this.west >>> shift) & 255;
            const b = (this.north >>> shift) & 255;
            const c = (this.northWest >>> shift) & 255;
            let g = Math.max(Math.min(a, b), Math.min(Math.max(a, b), a + b - c));
            if (s >= 2) {
                g = Math.max(0, Math.min(255, g + greenChange));
            }
            const busy = Math.min(15, (Math.abs(a - c) + Math.abs(b - c)) >> 2);
            let difference = toByte(((value >>> shift) & 255) - g);
            let zigzag = ((difference << 1) ^ (difference >> 31)) & 255;
            let r = 1;
            for (let i = 7; i >= 0; i--) {
                const rs = (0, wire_coder_1.hash)(r, s);
                this.context((0, wire_coder_1.hash3)(r, s, 9700));
                this.context((0, wire_coder_1.hash3)(rs, busy, 9701));
                this.context((0, wire_coder_1.hash3)(rs, Math.min(magnitude, 20), 9702));
                this.context((0, wire_coder_1.hash3)((0, wire_coder_1.hash)(rs, g >> 2), busy, 9706));
                r = (r << 1) | this.bit((zigzag >> i) & 1, 20 + s);
            }
            zigzag = r & 255;
            difference = (zigzag >>> 1) ^ -(zigzag & 1);
            const channel = (g + difference) & 255;
            if (s === 1) {
                greenChange = channel - g;
            }
            magnitude = s === 0 ? 0 : magnitude + zigzag;
            result |= channel << shift;
        }
        return result;
    }
}
exports.WireModel = WireModel;
