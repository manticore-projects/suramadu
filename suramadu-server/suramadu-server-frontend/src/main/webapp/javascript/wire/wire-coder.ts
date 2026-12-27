/*
 * Turns yes/no decisions into bytes and back. Twin of WireCoder.java, which explains how it works.
 *
 * EVERY CALCULATION HAS TO GIVE THE SAME RESULT AS IN JAVA: 32 bit integers (Math.imul, | 0) and
 * the basic operations of double. No Math.exp or Math.log, they differ between browsers.
 */

/** The writer may leave out so many zeros at the end. Reading further means damaged data. */
const MAX_MISSING = 32;
const MAX_CONTEXTS = 10;
const COUNT_LIMIT = 127;
const LEARNING_RATE = 0.02;
const START_WEIGHT = 0.27;

const STRETCH = new Float64Array(4096);
const SQUASH = new Float64Array(4097);
const RATE = new Int32Array(128);

function ln(value: number): number {
    let v = value;
    let e = 0;
    while (v >= 2) {
        v /= 2;
        e++;
    }
    while (v < 1) {
        v *= 2;
        e--;
    }
    const y = (v - 1) / (v + 1);
    const square = y * y;
    let sum = 0;
    let term = y;
    for (let i = 1; i < 60; i += 2) {
        sum += term / i;
        term *= square;
    }
    return 2 * sum + e * 0.6931471805599453;
}

function exp(value: number): number {
    const v = value / 1024;
    let sum = 1;
    let term = 1;
    for (let i = 1; i < 20; i++) {
        term *= v / i;
        sum += term;
    }
    for (let i = 0; i < 10; i++) {
        sum *= sum;
    }
    return sum;
}

for (let i = 0; i < 4096; i++) {
    const p = (i + 0.5) / 4096;
    STRETCH[i] = ln(p / (1 - p));
}
for (let i = 0; i <= 4096; i++) {
    SQUASH[i] = 1 / (1 + exp(-(i - 2048) / 170.0));
}
for (let i = 0; i < RATE.length; i++) {
    RATE[i] = Math.floor(65536 / (i + 1.6));
}

function squash(x: number): number {
    let q = x * 170 + 2048;
    if (q < 0.001) {
        q = 0.001;
    }
    if (q > 4095.99) {
        q = 4095.99;
    }
    const i = q | 0;
    return SQUASH[i] + (SQUASH[i + 1] - SQUASH[i]) * (q - i);
}

export function hash(a: number, b: number): number {
    return Math.imul((Math.imul(a, 0x2C1B3C6D) + b) | 0, 0x297A2D39) ^ (a >>> 13);
}

export function hash3(a: number, b: number, c: number): number {
    return hash(hash(a, b), c);
}

/** Growing byte array. */
export class WireBuffer {
    private bytes = new Uint8Array(256);
    public length = 0;

    public write(b: number) {
        if (this.length === this.bytes.length) {
            this.grow(this.length * 2);
        }
        this.bytes[this.length++] = b;
    }

    public writeAll(source: Uint8Array) {
        if (this.length + source.length > this.bytes.length) {
            this.grow(Math.max(this.bytes.length * 2, this.length + source.length));
        }
        this.bytes.set(source, this.length);
        this.length += source.length;
    }

    private grow(size: number) {
        const bytes = new Uint8Array(size);
        bytes.set(this.bytes);
        this.bytes = bytes;
    }

    public toTrimmedBytes(): Uint8Array {
        let n = this.length;
        while (n > 1 && this.length - n < MAX_MISSING && this.bytes[n - 1] === 0) {
            n--;
        }
        return this.bytes.slice(0, n);
    }

    public toBytes(): Uint8Array {
        return this.bytes.slice(0, this.length);
    }
}

export class WireCoder {

    // Range coder. low has up to 33 bits, range and code are unsigned 32 bit
    private low = 0;
    private range = 0;
    private pending = 0;
    private carried = -1;
    private out = new WireBuffer();
    private in: Uint8Array = new Uint8Array(0);
    private position = 0;
    private code = 0;

    // Prediction. A slot has the probability in the upper 22 bits, below how often it was used
    private readonly slots: Int32Array;
    private readonly slotMask: number;
    private readonly weights: Float64Array;
    private readonly fieldWeights: Float64Array;
    private readonly contexts = new Int32Array(MAX_CONTEXTS);
    private readonly inputs = new Float64Array(MAX_CONTEXTS);
    private count = 0;

    /** Selects the second set of weights. */
    protected weightField = 0;

    constructor(protected readonly writing: boolean, slotBits: number, selectors: number, fields: number) {
        this.slots = new Int32Array(1 << slotBits).fill(1 << 31);
        this.slotMask = this.slots.length - 1;
        this.weights = new Float64Array(selectors * MAX_CONTEXTS).fill(START_WEIGHT);
        this.fieldWeights = new Float64Array(fields * MAX_CONTEXTS).fill(START_WEIGHT);
    }

    // ─── Range coder ────────────────────────────────────────────────────

    protected startWriting() {
        this.out = new WireBuffer();
        this.low = 0;
        this.range = 0xFFFFFFFF;
        this.pending = 0;
        this.carried = -1;
    }

    protected startReading(bytes: Uint8Array) {
        this.in = bytes;
        this.position = 0;
        this.range = 0xFFFFFFFF;
        this.code = 0;
        for (let i = 0; i < 4; i++) {
            this.code = ((this.code << 8) | this.next()) >>> 0;
        }
    }

    private next(): number {
        if (this.position < this.in.length) {
            return this.in[this.position++];
        }
        if (this.position++ > this.in.length + MAX_MISSING + 4) {
            throw new Error("Damaged message");
        }
        return 0;
    }

    private shift() {
        if (this.low < 0xFF000000 || this.low > 0xFFFFFFFF) {
            const carry = this.low > 0xFFFFFFFF ? 1 : 0;
            if (this.carried >= 0) {
                this.out.write(this.carried + carry);
            }
            for (; this.pending > 0; this.pending--) {
                this.out.write(255 + carry);
            }
            this.carried = ((this.low % 0x100000000) >>> 24) & 255;
        } else {
            this.pending++;
        }
        this.low = ((this.low % 0x1000000) * 256);
    }

    /** @param complete write all bytes, because something else follows */
    protected finishWriting(complete: boolean): WireBuffer {
        if (!complete) {
            const high = this.low + this.range - 1;
            for (let bits = 32; bits >= 0; bits--) {
                const size = Math.pow(2, bits);
                const candidate = Math.ceil(this.low / size) * size;
                if (candidate <= high) {
                    this.low = candidate;
                    break;
                }
            }
        }
        for (let i = 0; i < 5; i++) {
            this.shift();
        }
        return this.out;
    }

    /** @param probability of a 1, from 1 to 65535 */
    private codeBit(bit: number, probability: number): number {
        const bound = (this.range >>> 16) * probability;
        let result = bit;
        if (this.writing) {
            if (bit !== 0) {
                this.range = bound;
            } else {
                this.low += bound;
                this.range -= bound;
            }
            while (this.range < 0x1000000) {
                this.range = (this.range << 8) >>> 0;
                this.shift();
            }
        } else {
            if (this.code < bound) {
                this.range = bound;
                result = 1;
            } else {
                this.code -= bound;
                this.range -= bound;
                result = 0;
            }
            while (this.range < 0x1000000) {
                this.range = (this.range << 8) >>> 0;
                this.code = ((this.code << 8) | this.next()) >>> 0;
            }
        }
        return result;
    }

    /** A decision nobody can guess, such as the last digits of a number. */
    protected plainBit(bit: number): number {
        return this.codeBit(bit, 32768);
    }

    // ─── Prediction ─────────────────────────────────────────────────────

    protected context(contextHash: number) {
        const h = Math.imul(contextHash, 0x9E3779B1);
        this.contexts[this.count++] = (h ^ (h >>> 15)) & this.slotMask;
    }

    /** One decision in the contexts given before. The bit is ignored when reading. */
    protected bit(bit: number, selector: number): number {
        const { slots, weights, fieldWeights, contexts, inputs, count } = this;
        const w = selector * MAX_CONTEXTS;
        const u = this.weightField * MAX_CONTEXTS;
        let sumW = 0;
        let sumU = 0;
        for (let i = 0; i < count; i++) {
            const x = STRETCH[slots[contexts[i]] >>> 20];
            inputs[i] = x;
            sumW += x * weights[w + i];
            sumU += x * fieldWeights[u + i];
        }
        const p1 = squash((sumW + sumU) * 0.5);
        const probability = (p1 * 65536) | 0;
        const result = this.codeBit(bit, probability < 1 ? 1 : probability > 65535 ? 65535 : probability);

        const error = (result - p1) * LEARNING_RATE;
        const target = result === 1 ? (1 << 22) - 1 : 0;
        for (let i = 0; i < count; i++) {
            weights[w + i] += error * inputs[i];
            fieldWeights[u + i] += error * inputs[i];
            const slot = slots[contexts[i]];
            const used = slot & 1023;
            let p = slot >>> 10;
            p += Math.floor((target - p) * RATE[used] / 65536);
            slots[contexts[i]] = (p << 10) | (used < COUNT_LIMIT ? used + 1 : used);
        }
        this.count = 0;
        return result;
    }
}
