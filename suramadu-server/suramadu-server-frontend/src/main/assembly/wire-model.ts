/*
 * The browser's half of the wire format, compiled to WebAssembly by scripts/wire-wasm.js. Twin of
 * WireCoder.java and WireModel.java, which explain it. EVERY CALCULATION HAS TO GIVE THE SAME RESULT
 * AS THERE, always change both together; WireGoldenTest and scripts/wire-test.js compare them.
 *
 * Written in AssemblyScript. One instance serves one direction of one connection, and an
 * instruction that must not be reached ends a damaged message.
 */

const MAX_MISSING = 32;
const MAX_CONTEXTS = 4;
const COUNT_LIMIT = 127;
const START_WEIGHT = 4424;
const RUN_START = 2;
const MAX_EXPECTED_RUN = 64;
const RUN_TABLE = 1 << 12;
const MORE_BITS = 5004;
const ROW_CODED = 0;
const ROW_EARLIER = 1;
const ROW_ABOVE = 2;
const NUMBER = 0;
const FLOAT = 1;
const SYMBOL = 2;
const REFERENCE = 3;
const COLOR = 4;
const SELECTORS = 320;
const MIN_MATCH = 4;
const MAX_GUESSES = 16;
const BUCKET = 4;
const MAX_TEXT = 4096;
const TEXT_SIZE = 1 << 16;
const TEXT_TABLE = 1 << 14;
const MAX_TEXT_MATCH = 24;
const COLUMNS = 1 << 12;
const COLOR_TABLE = 1 << 16;
const MAX_KEPT = 1 << 20;
const LONG_RUN = 16;
const LONG_HASH_FACTOR = 0x2f0b4c47 << 4;

// @ts-ignore: decorator
@inline
function getInt(p: usize, i: i32): i32 {
    return load<i32>(p + ((<usize>i) << 2));
}

// @ts-ignore: decorator
@inline
function setInt(p: usize, i: i32, v: i32): void {
    store<i32>(p + ((<usize>i) << 2), v);
}

// @ts-ignore: decorator
@inline
function getByte(p: usize, i: i32): i32 {
    return load<u8>(p + <usize>i);
}

// @ts-ignore: decorator
@inline
function setByte(p: usize, i: i32, v: i32): void {
    store<u8>(p + <usize>i, v);
}

function zero(n: i32): usize {
    const p = heap.alloc(n);
    memory.fill(p, 0, n);
    return p;
}

function ln(value: f64): f64 {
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
    let sum: f64 = 0;
    let term = y;
    for (let i = 1; i < 60; i += 2) {
        sum += term / <f64>i;
        term *= square;
    }
    return 2 * sum + <f64>e * 0.6931471805599453;
}

function exp(value: f64): f64 {
    const v = value / 1024;
    let sum: f64 = 1;
    let term: f64 = 1;
    for (let i = 1; i < 20; i++) {
        term *= v / <f64>i;
        sum += term;
    }
    for (let i = 0; i < 10; i++) sum *= sum;
    return sum;
}

const STRETCH = zero(4096 * 2);
const SQUASH = zero(4096 * 4);
const RATE = zero(128 * 4);
for (let i = 0; i < 4096; i++) {
    store<i16>(STRETCH + ((<usize>i) << 1), <i16>Math.floor(ln((<f64>i + 0.5) / (4095.5 - <f64>i)) * 170 + 0.5));
    const p = <i32>(65536 / (1 + exp(-(<f64>(i - 2048)) / 170.0)));
    setInt(SQUASH, i, p < 1 ? 1 : p > 65535 ? 65535 : p);
}
for (let i = 0; i < 128; i++) setInt(RATE, i, <i32>Math.floor(65536 / (<f64>i + 1.6)));

// @ts-ignore: decorator
@inline
function hash(a: i32, b: i32): i32 {
    return ((a * 0x2c1b3c6d + b) * 0x297a2d39) ^ (a >>> 13);
}

// @ts-ignore: decorator
@inline
function hash3(a: i32, b: i32, c: i32): i32 {
    return hash(hash(a, b), c);
}
let slots: usize = 0;
let slotMask = 0;
let weights: usize = 0;
let fieldWeights: usize = 0;
const contexts = zero(MAX_CONTEXTS * 4);
const states = zero(MAX_CONTEXTS * 4);
const inputs = zero(MAX_CONTEXTS * 4);
let count = 0;
let weightField = 0;
let writing = false;
let out: usize = 0;
let outSize = 0;
let outEnd = 0;
let low: u64 = 0;
let pending = 0;
let carried = -1;
let input: usize = 0;
let inputLength = 0;
let position = 0;
let range: u32 = 0;
let code: u32 = 0;
let history: usize = 0;
let historyField: usize = 0;
let mask = 0;
let historyEnd = 1;
let longSequence: usize = 0;
let shortSequence: usize = 0;
let match = 0;
let matchLength = 0;
let misses = 0;
let longHash = 0;
let previous1 = 0;
let previous2 = 0;
let previous3 = 0;
let previous4 = 0;
let last: usize = 0;
let beforeLast: usize = 0;
let fieldHits: usize = 0;
let followers: usize = 0;
let longFollowers: usize = 0;
let buckets: usize = 0;
let bucketMask = 0;
let missed: usize = 0;
let lastBits: usize = 0;
let streak = 0;
let inRun = false;
let run = 0;
let runField = 0;
let runContext1 = 0;
let runContext2 = 0;
let runContext3 = 0;
let expectedRun = 0;
let lastRun = 0;
const runs = zero(RUN_TABLE * 4);
const guesses = zero(64);
const guessKind = zero(64);
let guessCount = 0;
let extraGuess = 0;
let hasExtraGuess = false;
let valueCount = 0;
let maxValues = 0;
let checksum = 0;
let column = 0;

export function setColumn(c: i32): void {
    column = c;
}

export function guessNext(v: i32): void {
    extraGuess = v;
    hasExtraGuess = true;
}

export function init(write: bool, slotBits: i32, tableBits: i32, fields: i32, max: i32): void {
    writing = write;
    const n = 1 << slotBits;
    slots = heap.alloc(n << 2);
    for (let i = 0; i < n; i++) setInt(slots, i, 1 << 31);
    slotMask = n - 1;
    weights = heap.alloc(SELECTORS * MAX_CONTEXTS * 4);
    for (let i = 0; i < SELECTORS * MAX_CONTEXTS; i++) setInt(weights, i, START_WEIGHT);
    fieldWeights = heap.alloc(fields * MAX_CONTEXTS * 4);
    for (let i = 0; i < fields * MAX_CONTEXTS; i++) setInt(fieldWeights, i, START_WEIGHT);
    const s = 4 << tableBits;
    history = zero(s);
    historyField = zero(s);
    missed = zero(1 << tableBits);
    lastBits = zero((fields + MORE_BITS) * 4);
    longSequence = zero(s);
    shortSequence = zero(s);
    followers = zero(s);
    longFollowers = zero(s);
    mask = (1 << tableBits) - 1;
    buckets = zero((BUCKET << (tableBits - 3)) * 4);
    bucketMask = (1 << (tableBits - 3)) - 1;
    last = zero(fields * 4);
    beforeLast = zero(fields * 4);
    fieldHits = zero(fields * 4);
    maxValues = max;
}

function next(): u32 {
    if (position < inputLength) return load<u8>(input + position++);
    if (position++ > inputLength + MAX_MISSING + 4) unreachable();
    return 0;
}

export function start(n: i32): usize {
    if (input) heap.free(input);
    input = heap.alloc(n);
    inputLength = n;
    return input;
}

export function begin(): void {
    valueCount = 0;
    position = 0;
    range = 0xffffffff;
    code = 0;
    if (writing) {
        outEnd = 0;
        low = 0;
        pending = 0;
        carried = -1;
        return;
    }
    for (let i = 0; i < 4; i++) code = (code << 8) | next();
}

function write(b: i32): void {
    if (outEnd == outSize) {
        outSize = outSize * 2 + 256;
        const p = heap.alloc(outSize);
        if (out) {
            memory.copy(p, out, outEnd);
            heap.free(out);
        }
        out = p;
    }
    setByte(out, outEnd++, b);
}

function shift(): void {
    if (low < 0xff000000 || low > 0xffffffff) {
        const carry = <i32>(low >> 32);
        if (carried >= 0) write(carried + carry);
        for (; pending > 0; pending--) write(255 + carry);
        carried = <i32>(low >> 24) & 255;
    } else pending++;
    low = (low & 0xffffff) << 8;
}

/** @return how many bytes there are at written() */
export function finish(complete: bool): i32 {
    if (!complete) {
        const high = low + <u64>range - 1;
        for (let bits: u64 = 32; ; bits--) {
            const size = (<u64>1 << bits) - 1;
            const candidate = (low + size) & ~size;
            if (candidate <= high || bits == 0) {
                low = candidate;
                break;
            }
        }
    }
    for (let i = 0; i < 5; i++) shift();
    if (!complete) {
        const shortest = max(1, outEnd - MAX_MISSING);
        while (outEnd > shortest && getByte(out, outEnd - 1) == 0) outEnd--;
    }
    return outEnd;
}

export function written(): usize {
    return out;
}

function codeBit(b: i32, probability: u32): i32 {
    const bound = (range >>> 16) * probability;
    if (writing) {
        if (b != 0) range = bound;
        else {
            low += <u64>bound;
            range -= bound;
        }
        while (range < 0x1000000) {
            range <<= 8;
            shift();
        }
        return b;
    }
    let r: i32;
    if (code < bound) {
        range = bound;
        r = 1;
    } else {
        code -= bound;
        range -= bound;
        r = 0;
    }
    while (range < 0x1000000) {
        range <<= 8;
        code = (code << 8) | next();
    }
    return r;
}

function plainBit(b: i32): i32 {
    return codeBit(b, 32768);
}

// @ts-ignore: decorator
@inline
function context(ch: i32): void {
    const h = ch * <i32>0x9e3779b1;
    setInt(contexts, count++, (h ^ (h >>> 15)) & slotMask);
}

function bit(b: i32, selector: i32): i32 {
    const n = count;
    const w = weights + <usize>(selector * MAX_CONTEXTS * 4);
    const u = fieldWeights + <usize>(weightField * MAX_CONTEXTS * 4);
    let sum = 0;
    for (let i = 0; i < n; i++) {
        const s = getInt(slots, getInt(contexts, i));
        const x: i32 = load<i16>(STRETCH + ((<usize>(s >>> 20)) << 1));
        setInt(states, i, s);
        setInt(inputs, i, x);
        sum += x * (getInt(w, i) + getInt(u, i));
    }
    const probability = getInt(SQUASH, max(0, min(4095, (sum >> 15) + 2048)));
    const r = codeBit(b, probability);
    const error = (r << 16) - probability;
    const target = r == 1 ? (1 << 22) - 1 : 0;
    for (let i = 0; i < n; i++) {
        const change = (getInt(inputs, i) * error + 0x4000) >> 15;
        setInt(w, i, getInt(w, i) + change);
        setInt(u, i, getInt(u, i) + change);
        const s = getInt(states, i);
        const used = s & 1023;
        let p = s >>> 10;
        p += (((target - p) >> 7) * getInt(RATE, used)) >> 9;
        setInt(slots, getInt(contexts, i), (p << 10) | (used < COUNT_LIMIT ? used + 1 : used));
    }
    count = 0;
    return r;
}

// @ts-ignore: decorator
@inline
function bitsToFloat(b: i32): f32 {
    return reinterpret<f32>(b);
}

// @ts-ignore: decorator
@inline
function floatToBits(f: f32): i32 {
    return reinterpret<i32>(f);
}

// @ts-ignore: decorator
@inline
function toByte(v: i32): i32 {
    return (v << 24) >> 24;
}

// @ts-ignore: decorator
@inline
function kindOf(c: i32): i32 {
    return c >= 48 && c <= 57 ? 1 : c == 44 || c == 46 || c == 45 || c == 32 ? 2 : c == 0 ? 0 : 3;
}

// @ts-ignore: decorator
@inline
function min(a: i32, b: i32): i32 {
    return a < b ? a : b;
}

// @ts-ignore: decorator
@inline
function max(a: i32, b: i32): i32 {
    return a > b ? a : b;
}

function guess(v: i32, k: i32): void {
    for (let i = 0; i < guessCount; i++) if (getInt(guesses, i) == v) return;
    setInt(guesses, guessCount, v);
    setInt(guessKind, guessCount++, k);
}

export function value(field: i32, v: i32, kind: i32, ctx: i32): i32 {
    if (++valueCount > maxValues) unreachable();
    const l1 = getInt(last, field),
        l2 = getInt(beforeLast, field);
    const longIndex = (hash(longHash, field) >>> 7) & mask,
        shortIndex = (hash3(hash3(previous1, previous2, previous3), previous4, field) >>> 7) & mask;
    if (matchLength < MIN_MATCH) {
        const p = getInt(longSequence, longIndex);
        if (p > 0 && getInt(historyField, p) == field && p != match) {
            match = p;
            matchLength = MIN_MATCH;
            misses = 0;
        }
    }
    const near = getInt(shortSequence, shortIndex);
    const matching = match > 0 && getInt(historyField, match) == field && match != historyEnd;
    const followerIndex = (hash3(field, l1, 1) >>> 5) & mask,
        longFollowerIndex = (hash(hash3(field, l1, l2), previous1) >>> 5) & mask,
        sequenceIndex = (hash(hash3(field, previous1, previous2), 7) >>> 5) & mask;
    const place = kind == REFERENCE || kind == FLOAT ? column : previous2;
    const bucket = ((hash3(field, place, 3) >>> 6) & bucketMask) * BUCKET;
    const isNear = near > 0 && getInt(historyField, near) == field;
    const expected = matching ? getInt(history, match) : isNear ? getInt(history, near) : getInt(longFollowers, longFollowerIndex);
    const length = matching ? min(matchLength, 15) : 0;
    const fieldHistory = getInt(fieldHits, field);
    let result = v;
    const counted = streak >= RUN_START;
    let hit = counted && isInRun(field, expected == v, matching, length);
    weightField = field;
    if (hit) {
        result = expected;
        setInt(fieldHits, field, (fieldHistory << 3) | 1);
    } else {
        if (counted) streak = 0;
        guessCount = 0;
        guess(expected, matching ? 0 : isNear ? 7 : 1);
        if (isNear) guess(getInt(history, near), 7);
        guess(getInt(longFollowers, longFollowerIndex), 1);
        guess(getInt(followers, sequenceIndex), 2);
        guess(getInt(followers, followerIndex), 3);
        guess(l1, 4);
        if (kind == NUMBER) guess(l1 + (l1 - l2), 5);
        else if (kind == FLOAT) {
            const next1: f32 = <f32>(bitsToFloat(l1) * <f32>2) - bitsToFloat(l2);
            if (next1 == next1) guess(floatToBits(next1), 5);
        }
        if (hasExtraGuess) guess(extraGuess, 6);
        const fromBucket = kind == REFERENCE ? BUCKET : kind == FLOAT ? 1 : 2;
        for (let i = 0; i < fromBucket; i++) {
            const b = getInt(buckets, bucket + i);
            if (b != 0) guess(b, 8 + i);
        }
        const contextHash = hash(field, ctx),
            historyHash = hash(field, fieldHistory & 255);
        for (let i = counted ? 1 : 0; i < guessCount && !hit; i++) {
            const k = getInt(guessKind, i),
                g = getInt(guesses, i);
            context(hash3(contextHash, k, length + 1000));
            context(hash3(historyHash, k, i + 300));
            context(hash3(hash(field, g), k, i + 500));
            context(hash3(bucket, k, i + 600));
            if (bit(g == v ? 1 : 0, 64 + k * 16 + length) == 1) {
                hit = true;
                result = g;
                streak = i == 0 ? streak + 1 : 0;
                setInt(fieldHits, field, (fieldHistory << 3) | (i == 0 ? 1 : i == 1 ? 2 : 3));
            }
        }
        if (!hit) {
            streak = 0;
            switch (kind) {
                case FLOAT:
                    result = surprisingFloat(field, v, l1, ctx, fieldHistory);
                    break;
                case COLOR:
                    result = surprisingColor(field, v, l1);
                    break;
                case SYMBOL:
                    result = number(field, v, ctx);
                    break;
                default:
                    result = l1 + number(field, v - l1, ctx);
            }
            setInt(fieldHits, field, fieldHistory << 3);
        }
    }
    hasExtraGuess = false;
    if (matching) {
        if (getInt(history, match) == result) {
            matchLength++;
            misses = 0;
        } else {
            matchLength = 0;
            if (++misses > 16) match = 0;
        }
    }
    if (match > 0) match = (match + 1) & mask;
    let j = 0;
    while (j < BUCKET - 1 && getInt(buckets, bucket + j) != result) j++;
    for (; j > 0; j--) setInt(buckets, bucket + j, getInt(buckets, bucket + j - 1));
    setInt(buckets, bucket, result);
    setInt(history, historyEnd, result);
    setInt(historyField, historyEnd, field);
    setByte(missed, historyEnd, expected != result ? 1 : 0);
    setInt(shortSequence, shortIndex, historyEnd);
    setInt(longSequence, longIndex, historyEnd);
    longHash = (longHash + hash3(result, field, 1)) * LONG_HASH_FACTOR;
    historyEnd = (historyEnd + 1) & mask;
    if (historyEnd == 0) historyEnd = 1;
    setInt(followers, followerIndex, result);
    setInt(longFollowers, longFollowerIndex, result);
    setInt(followers, sequenceIndex, result);
    setInt(beforeLast, field, l1);
    setInt(last, field, result);
    previous4 = previous3;
    previous3 = previous2;
    previous2 = previous1;
    previous1 = hash(result, field);
    checksum = hash(checksum, result);
    return result;
}

function isInRun(field: i32, right: bool, matching: bool, length: i32): bool {
    if (!inRun) {
        inRun = true;
        run = 0;
        runField = field;
        runContext1 = hash(previous1, field);
        runContext2 = hash(hash3(previous1, previous2, previous3), field);
        runContext3 = hash(field, length);
        expectedRun = getInt(runs, (runContext2 >>> 7) & (RUN_TABLE - 1));
        if (matching) {
            expectedRun = 0;
            let p = match;
            while (expectedRun < MAX_EXPECTED_RUN && getByte(missed, p) == 0 && p != historyEnd) {
                expectedRun++;
                p = (p + 1) & mask;
            }
        }
        if (!writing) run = lengthOfRun(0);
    }
    if (writing) {
        if (right) {
            run++;
            return true;
        }
        lengthOfRun(run);
    } else if (run > 0) {
        run--;
        return true;
    }
    inRun = false;
    return false;
}

function endRun(): void {
    if (inRun) {
        inRun = false;
        if (writing) lengthOfRun(run);
        else if (run != 0) unreachable();
    }
}

function lengthOfRun(v: i32): i32 {
    const field = weightField;
    weightField = runField;
    let result = expectedRun;
    context(hash(runContext3, 11000));
    context(hash(runContext1, 11001));
    context(hash3(expectedRun, runField, 11003));
    context(hash3(lastRun, expectedRun, 11004));
    if (bit(v == expectedRun ? 1 : 0, 300 + min(expectedRun, 7)) == 0) {
        const bits = 32 - clz(v + 1),
            expectedBits = 32 - clz(expectedRun + 1);
        let n = 1;
        while (true) {
            context(hash3(n, expectedBits, 11010));
            context(hash3(runField, n, 11011));
            context(hash3(runContext1, n, 11012));
            if (bit(n < bits ? 1 : 0, 308 + min(n, 7)) == 0) break;
            if (++n > 24) unreachable();
        }
        let r = 1;
        for (let i = n - 2; i >= 0; i--) {
            context(hash3(hash(n, i), r, 11020));
            context(hash3(hash(runField, n), r, 11021));
            context(hash3(hash(runContext1, n), r, 11022));
            r = (r << 1) | bit(((v + 1) >> i) & 1, 316);
        }
        result = r - 1;
    }
    setInt(runs, (runContext2 >>> 7) & (RUN_TABLE - 1), min(result, MAX_EXPECTED_RUN));
    lastRun = min(result, 20);
    weightField = field;
    return result;
}

function number(field: i32, v: i32, ctx: i32): i32 {
    const zigzag = (v << 1) ^ (v >> 31);
    let bits = 32 - clz(zigzag);
    const before = getInt(lastBits, field);
    const contextHash = hash(field, ctx);
    context(hash3(field, before, 5001));
    context(hash3(contextHash, before, 6001));
    context(hash(before, 7001));
    if (bit(bits == before ? 1 : 0, 317) == 1) bits = before;
    else {
        let k = 1;
        for (let i = 5; i >= 0; i--) {
            context(hash3(field, k, 5000));
            context(hash3(contextHash, k, 6000));
            context(hash(k, 7000));
            k = (k << 1) | bit((bits >> i) & 1, 1 + i);
        }
        bits = k & 63;
        if (bits > 32) unreachable();
    }
    setInt(lastBits, field, bits);
    if (bits <= 1) return bits == 0 ? 0 : -1;
    let r = 1;
    for (let i = bits - 2; i >= 0; i--) {
        let b = (zigzag >>> i) & 1;
        const depth = bits - 2 - i;
        if (depth < 4 || i == 0) {
            context(hash3(hash(field, bits), i, depth < 4 ? r : 77));
            context(hash3(bits, i * 64 + 8000, depth < 3 ? r : 78));
            b = bit(b, 10 + min(depth, 5) + (i == 0 ? 8 : 0));
        } else b = plainBit(b);
        r = (r << 1) | b;
    }
    return (r >>> 1) ^ -(r & 1);
}

function isFraction(a: f32, scale: f32): bool {
    const scaled: f32 = a * scale;
    return scaled == <f32>Math.floor(<f64>scaled) && Math.abs(<f64>scaled) < 4e6
        && floatToBits(<f32>(<f64><i32>scaled / <f64>scale)) == floatToBits(a);
}

function surprisingFloat(field: i32, v: i32, before: i32, ctx: i32, fieldHistory: i32): i32 {
    const a = bitsToFloat(v);
    const best = !writing ? 0 : isFraction(a, 1) ? 0 : isFraction(a, 64) ? 1 : isFraction(a, 1000) ? 3 : 2;
    let form = 0;
    context(hash(field, 9001));
    context(hash3(field, fieldHistory & 63, 9002));
    if (bit(best == 0 ? 1 : 0, 30) != 1) {
        context(hash(field, 9003));
        context(9004);
        if (bit(best == 1 ? 1 : 0, 31) == 1) form = 1;
        else {
            context(hash(field, 9005));
            context(9006);
            form = bit(best == 3 ? 1 : 0, 31) == 1 ? 3 : 2;
        }
    }
    if (form == 2) {
        let r = 1;
        for (let i = 31; i >= 0; i--) {
            let b = (v >>> i) & 1;
            if (i >= 15) {
                context(hash3(field, r, 9100));
                context(hash(r, 9101));
                b = bit(b, 32);
            } else b = plainBit(b);
            r = (r << 1) | b;
        }
        return r;
    }
    const scale: f64 = form == 0 ? 1 : form == 1 ? 64 : 1000;
    let near: f64 = <f64>bitsToFloat(before);
    let base = 0;
    if (near == near) {
        if (near > 1e6) near = 1e6;
        if (near < -1e6) near = -1e6;
        base = <i32>Math.floor(near * scale + 0.5);
    }
    const change = writing ? <i32>(a * <f32>scale) - base : 0;
    const s = base + number(form == 0 ? field : field + 5000 + form, change, ctx);
    return floatToBits(<f32>(<f64>s / scale));
}

function surprisingColor(field: i32, v: i32, before: i32): i32 {
    let result = 0,
        change = 0;
    for (let i = 0; i < 4; i++) {
        const shift = i == 0 ? 16 : i == 1 ? 24 : i == 2 ? 8 : 0;
        const old = (before >>> shift) & 255;
        const base = i == 0 || i == 3 ? old : old + change;
        let d = toByte(((v >>> shift) & 255) - base);
        context(hash3(i, max(-9, min(9, change)), 9300));
        context(hash3(field, i, 9301));
        if (bit(d != 0 ? 1 : 0, 33) == 1) {
            const bits = d & 255;
            let r = 1;
            for (let b = 7; b >= 0; b--) {
                context(hash3(r, i, 9400));
                context(hash(r, 9401));
                r = (r << 1) | bit((bits >> b) & 1, 34);
            }
            d = toByte(r);
        } else d = 0;
        const ch = (base + d) & 255;
        if (i < 3) change = toByte(ch - old);
        result |= ch << shift;
    }
    return result;
}

export function check(): void {
    endRun();
    for (let i = 28; i < 32; i++) {
        const expected = (checksum >>> i) & 1;
        if (plainBit(expected) != expected) unreachable();
    }
}

// ─── Text ───────────────────────────────────────────────────────────

const textBuffer = zero(TEXT_SIZE);
let textEnd = 8;
const textTable = zero(TEXT_TABLE * 4);
let textMatch = 0;
let textMatchLength = 0;
const columnText = zero(COLUMNS * 4);
const columnLength = zero(COLUMNS * 4);
const output = zero(MAX_TEXT + 8);

// @ts-ignore: decorator
@inline
function textAt(p: i32): i32 {
    return load<u8>(textBuffer + <usize>(p & (TEXT_SIZE - 1)));
}

/** Where the text is, before writing and after reading it. */
export function characters(): usize {
    return output;
}

/**
 * @param zeroEnded whether a zero follows; otherwise the length is written
 * @return the length
 */
export function text(field: i32, zeroEnded: bool, bytes: i32): i32 {
    endRun();
    const length = zeroEnded ? -1 : number(field, bytes, 1);
    if (length > MAX_TEXT) unreachable();
    const c = (hash(column, field) >>> 6) & (COLUMNS - 1);
    const above = <usize>getInt(columnText, c),
        aboveLength = getInt(columnLength, c);
    weightField = field;
    store<u8>(textBuffer + <usize>(textEnd++ & (TEXT_SIZE - 1)), 0);
    textMatchLength = 0;
    let n = 0;
    for (let i = 0; length < 0 || i < length; i++) {
        const b = character(field, writing && i < bytes ? getByte(output, i) : 0, i, above, aboveLength);
        if (b == 0 && length < 0) break;
        if (i > MAX_TEXT) unreachable();
        store<u8>(output + n++, b);
    }
    if (above) heap.free(above);
    const p = heap.alloc(n + 1);
    memory.copy(p, output, n);
    setInt(columnText, c, <i32>p);
    setInt(columnLength, c, n);
    return n;
}

function character(field: i32, v: i32, index: i32, above: usize, aboveLength: i32): i32 {
    const c1 = textAt(textEnd - 1),
        c2 = textAt(textEnd - 2),
        c3 = textAt(textEnd - 3),
        c4 = textAt(textEnd - 4),
        c5 = textAt(textEnd - 5);
    const order3 = hash3(c1, c2, c3);
    const entry = (hash3(order3, c4, c5) >>> 4) & (TEXT_TABLE - 1);
    if (textMatchLength == 0) {
        textMatch = getInt(textTable, entry);
        if (textMatch > 0)
            while (
                textMatchLength < MAX_TEXT_MATCH &&
                textAt(textMatch - 1 - textMatchLength) == textAt(textEnd - 1 - textMatchLength)
            )
                textMatchLength++;
    }
    const matching = textMatchLength;
    const expected = matching > 0 ? textAt(textMatch) : -1;
    const above1 = index < aboveLength ? <i32>load<u8>(above + index) : 0,
        above2 = index + 1 < aboveLength ? <i32>load<u8>(above + index + 1) : 0;
    const shape = kindOf(c1) * 64 + kindOf(c2) * 16 + kindOf(c3) * 4 + kindOf(c4);
    const place = min(index, 3),
        kind = kindOf(c1);
    let r = 1;
    if (expected >= 0) {
        context(hash3(matching, field, 12000));
        context(hash3(expected, c1, 12001));
        context(hash3(order3, expected, 12002));
        context(hash(hash3(above1, expected, 12003), min(matching, 8)));
        if (bit(v == expected ? 1 : 0, 41 + matching / 5) == 1) r = expected | 256;
    }
    for (let i = 7; i >= 0 && r < 256; i--) {
        context(hash(hash3(r, 1, field), column));
        context(hash(hash(r, 2), c1));
        context(hash3(hash3(r, 6, column), shape, place));
        context(hash3(hash3(r, 7, above1), above2, kind));
        r = (r << 1) | bit((v >> i) & 1, 40);
    }
    const res = r & 255;
    checksum = hash(checksum, res);
    setInt(textTable, entry, textEnd);
    store<u8>(textBuffer + <usize>(textEnd++ & (TEXT_SIZE - 1)), res);
    if (matching > 0) {
        if (expected == res) {
            textMatchLength = min(matching + 1, MAX_TEXT_MATCH);
            textMatch++;
        } else textMatchLength = 0;
    }
    return res;
}
// ─── Pictures ───────────────────────────────────────────────────────

let colorTable: usize = 0;
const recentPixels = zero(40 * 4);
const recentWidth = zero(40 * 4);
const recentHeight = zero(40 * 4);
let recentCount = 0;
let west = 0;
let north = 0;
let northWest = 0;
let northEast = 0;
let earlier = 0;
let colorIndex = 0;
export let imageWidth: i32 = 0;
export let imageHeight: i32 = 0;
export let imageChannels: i32 = 0;

function expectedPixel(pixels: usize, old: usize, w: i32, i: i32, x: i32): i32 {
    north = i >= w ? getInt(pixels, i - w) : x > 0 ? getInt(pixels, i - 1) : 0;
    west = x > 0 ? getInt(pixels, i - 1) : north;
    northWest = i >= w && x > 0 ? getInt(pixels, i - w - 1) : north;
    northEast = i >= w && x < w - 1 ? getInt(pixels, i - w + 1) : north;
    earlier = old ? getInt(old, i) : north;
    colorIndex = (hash3(hash3(west, north, northEast), northWest, earlier) >>> 6) & (COLOR_TABLE - 1);
    const c = getInt(colorTable, colorIndex);
    return c != 0 ? c : old ? earlier : west;
}

/** Only for reading: the browser doesn't send pictures. */
export function image(field: i32): usize {
    imageWidth = value(field, 0, NUMBER, 0);
    imageHeight = value(field + 1, 0, NUMBER, 0);
    imageChannels = value(field + 2, 0, SYMBOL, 0);
    endRun();
    const w = imageWidth,
        h = imageHeight;
    const n = w * h;
    if (w <= 0 || h <= 0 || <i64>w * <i64>h > 1 << 22) unreachable();
    const pixels = zero(n * 4);
    if (!colorTable) colorTable = zero(COLOR_TABLE * 4);
    let old: usize = 0;
    for (let i = 0; i < recentCount && !old; i++)
        if (getInt(recentWidth, i) == w && getInt(recentHeight, i) == h) {
            old = <usize>getInt(recentPixels, i);
            for (let j = i; j < recentCount - 1; j++) {
                setInt(recentPixels, j, getInt(recentPixels, j + 1));
                setInt(recentWidth, j, getInt(recentWidth, j + 1));
                setInt(recentHeight, j, getInt(recentHeight, j + 1));
            }
            recentCount--;
        }
    weightField = field;
    let copied = 0;
    for (let start = 0; start < n; start += w) {
        const copy = copiedRow(old != 0, start > 0, copied);
        if (copy == ROW_CODED) row(pixels, old, w, start);
        else {
            const target = pixels + ((<usize>start) << 2);
            memory.copy(target, copy == ROW_EARLIER ? old + ((<usize>start) << 2) : target - ((<usize>w) << 2), w << 2);
        }
        copied = ((copied << 2) & 255) | copy;
        checksum = hash(checksum, getInt(pixels, start + w - 1));
    }
    if (old) heap.free(old);
    for (let j = recentCount; j > 0; j--) {
        setInt(recentPixels, j, getInt(recentPixels, j - 1));
        setInt(recentWidth, j, getInt(recentWidth, j - 1));
        setInt(recentHeight, j, getInt(recentHeight, j - 1));
    }
    setInt(recentPixels, 0, <i32>pixels);
    setInt(recentWidth, 0, w);
    setInt(recentHeight, 0, h);
    recentCount++;
    let kept = 0;
    for (let i = 0; i < recentCount; i++) {
        kept += getInt(recentWidth, i) * getInt(recentHeight, i);
        if (kept > MAX_KEPT || i >= 32) {
            for (let j = i; j < recentCount; j++) if (j > 0) heap.free(<usize>getInt(recentPixels, j));
            recentCount = i;
        }
    }
    return pixels;
}

function copiedRow(isKnown: bool, hasAbove: bool, copied: i32): i32 {
    if (isKnown) {
        context(hash(copied, 9800));
        context(hash(copied & 3, 9801));
        if (bit(0, 27) == 1) return ROW_EARLIER;
    }
    if (hasAbove) {
        context(hash(copied, 9802));
        context(hash(copied & 3, 9803));
        if (bit(0, 28) == 1) return ROW_ABOVE;
    }
    return ROW_CODED;
}

function row(pixels: usize, old: usize, w: i32, start: i32): void {
    let hitHistory = 0,
        length = 0,
        after = false;
    for (let x = 0; x < w; x++) {
        if (length >= LONG_RUN) {
            const n = runLength();
            if (n > w - x) unreachable();
            for (const stop = x + n; x < stop; x++) setInt(pixels, start + x, expectedPixel(pixels, old, w, start + x, x));
            if (x == w) break;
            length = 0;
            hitHistory = 0xffff;
            after = true;
        }
        const expected = expectedPixel(pixels, old, w, start + x, x);
        const same =
            (west == north ? 1 : 0) |
            (north == northWest ? 2 : 0) |
            (north == northEast ? 4 : 0) |
            (west == northWest ? 8 : 0) |
            (earlier == north ? 16 : 0) |
            (earlier == west ? 32 : 0);
        guessCount = 0;
        guess(expected, 0);
        guess(west, 1);
        guess(north, 2);
        guess(earlier, 3);
        guess(northEast, 4);
        guess(northWest, 5);
        let pixel = 0,
            hit = false;
        for (let j = after ? 1 : 0; j < guessCount && !hit; j++) {
            const k = getInt(guessKind, j),
                g = getInt(guesses, j);
            context(hash3(same, k, 9500));
            context(hash3(hitHistory & 255, k, 9501));
            context(hash3(g, k, 9502));
            context(j == 0 ? hash(colorIndex, 9503) : hash3(g, west, 9504 + k));
            if (bit(0, 36 + min(j, 3)) == 1) {
                hit = true;
                pixel = g;
                length = j == 0 ? length + 1 : 0;
                hitHistory = (hitHistory << 2) | (j == 0 ? 3 : 1);
            }
        }
        if (!hit) {
            pixel = surprisingPixel();
            length = 0;
            hitHistory <<= 2;
        }
        after = false;
        checksum = hash(checksum, pixel);
        setInt(pixels, start + x, pixel);
        setInt(colorTable, colorIndex, pixel);
    }
}

function runLength(): i32 {
    let n = 1;
    while (true) {
        context(hash(n - 1, 9600));
        if (bit(0, 25) == 0) break;
        if (++n > 24) unreachable();
    }
    let r = 1;
    for (let i = n - 2; i >= 0; i--) {
        context(hash3(hash(n, i), n - 2 - i < 3 ? r : 0, 9601));
        r = (r << 1) | bit(0, 26);
    }
    return r - 1;
}

function surprisingPixel(): i32 {
    let result = 0,
        greenChange = 0,
        magnitude = 0;
    for (let s = 0; s < 4; s++) {
        const shift = s == 0 ? 24 : s == 1 ? 8 : s == 2 ? 16 : 0;
        const a = (west >>> shift) & 255,
            b = (north >>> shift) & 255,
            c = (northWest >>> shift) & 255;
        let g = max(min(a, b), min(max(a, b), a + b - c));
        if (s >= 2) g = max(0, min(255, g + greenChange));
        const busy = min(15, (abs(a - c) + abs(b - c)) >> 2);
        let bits = 0;
        while (bits < 8) {
            const bs = hash(bits, s);
            context(hash(bs, 9700));
            context(hash3(bs, busy, 9701));
            context(hash3(bs, min(magnitude, 20), 9702));
            context(hash3(hash(bs, g >> 4), busy, 9706));
            if (bit(0, 20 + s) == 0) break;
            bits++;
        }
        let z = min(bits, 1);
        for (let i = bits - 2; i >= 0; i--) {
            let digit: i32;
            if (i >= bits - 3) {
                const zs = hash(z, s);
                context(hash3(zs, bits, 9710));
                context(hash3(zs, g >> 3, 9711));
                digit = bit(0, 318);
            } else digit = plainBit(0);
            z = (z << 1) | digit;
        }
        const ch = (g + ((z >>> 1) ^ -(z & 1))) & 255;
        if (s == 1) greenChange = ch - g;
        magnitude = s == 0 ? 0 : magnitude + z;
        result |= ch << shift;
    }
    return result;
}
