/*
 * Unpacks raw deflate data (RFC 1951). The browser's DecompressionStream only works
 * asynchronously, but messages must be read strictly in their order.
 */

const LENGTH_BASE = [3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31, 35, 43, 51, 59, 67, 83, 99, 115, 131, 163, 195, 227, 258];
const LENGTH_BITS = [0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5, 0];
const DISTANCE_BASE = [1, 2, 3, 4, 5, 7, 9, 13, 17, 25, 33, 49, 65, 97, 129, 193, 257, 385, 513, 769, 1025, 1537, 2049, 3073, 4097, 6145, 8193, 12289, 16385, 24577];
const CODE_LENGTH_ORDER = [16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15];

interface IHuffman {
    counts: Uint16Array;
    symbols: Uint16Array;
}

function huffman(lengths: ArrayLike<number>, start: number, n: number): IHuffman {
    const counts = new Uint16Array(16);
    const offsets = new Uint16Array(16);
    const symbols = new Uint16Array(n);
    for (let i = 0; i < n; i++) {
        counts[lengths[start + i]]++;
    }
    counts[0] = 0;
    for (let i = 1; i < 15; i++) {
        offsets[i + 1] = offsets[i] + counts[i];
    }
    for (let i = 0; i < n; i++) {
        if (lengths[start + i] !== 0) {
            symbols[offsets[lengths[start + i]]++] = i;
        }
    }
    return { counts, symbols };
}

/** @param known data the packed one can refer to, as if it came before */
export function inflate(input: Uint8Array, unpackedSize: number, known: Uint8Array): Uint8Array {
    const size = known.length + unpackedSize;
    const out = new Uint8Array(size);
    out.set(known);
    let written = known.length;
    let position = 0;
    let buffer = 0;
    let available = 0;

    const fail = () => new Error("Damaged message");
    const bits = (n: number): number => {
        while (available < n) {
            if (position >= input.length) {
                throw fail();
            }
            buffer |= input[position++] << available;
            available += 8;
        }
        const result = buffer & ((1 << n) - 1);
        buffer >>>= n;
        available -= n;
        return result;
    };
    const symbol = (h: IHuffman): number => {
        let code = 0;
        let first = 0;
        let index = 0;
        for (let length = 1; length < 16; length++) {
            code |= bits(1);
            const n = h.counts[length];
            if (code - n < first) {
                return h.symbols[index + code - first];
            }
            index += n;
            first = (first + n) << 1;
            code <<= 1;
        }
        throw fail();
    };

    let last = false;
    while (!last) {
        last = bits(1) === 1;
        const type = bits(2);
        if (type === 0) {
            buffer = 0;
            available = 0;
            const length = input[position] | (input[position + 1] << 8);
            position += 4;
            if (position + length > input.length || written + length > size) {
                throw fail();
            }
            out.set(input.subarray(position, position + length), written);
            position += length;
            written += length;
            continue;
        }
        let literals: IHuffman;
        let distances: IHuffman;
        if (type === 1) {
            const lengths = new Uint8Array(320);
            lengths.fill(8, 0, 144).fill(9, 144, 256).fill(7, 256, 280).fill(8, 280, 288).fill(5, 288, 318);
            literals = huffman(lengths, 0, 288);
            distances = huffman(lengths, 288, 30);
        } else if (type === 2) {
            const literalCount = bits(5) + 257;
            const distanceCount = bits(5) + 1;
            const codeCount = bits(4) + 4;
            const lengths = new Uint8Array(literalCount + distanceCount + 138);
            for (let i = 0; i < codeCount; i++) {
                lengths[CODE_LENGTH_ORDER[i]] = bits(3);
            }
            const codes = huffman(lengths, 0, 19);
            lengths.fill(0);
            for (let i = 0; i < literalCount + distanceCount;) {
                const s = symbol(codes);
                if (s < 16) {
                    lengths[i++] = s;
                } else {
                    const value = s === 16 && i > 0 ? lengths[i - 1] : 0;
                    const repeat = s === 16 ? 3 + bits(2) : s === 17 ? 3 + bits(3) : 11 + bits(7);
                    lengths.fill(value, i, i + repeat);
                    i += repeat;
                }
            }
            literals = huffman(lengths, 0, literalCount);
            distances = huffman(lengths, literalCount, distanceCount);
        } else {
            throw fail();
        }
        while (true) {
            const s = symbol(literals);
            if (s === 256) {
                break;
            }
            if (s < 256) {
                if (written >= size) {
                    throw fail();
                }
                out[written++] = s;
                continue;
            }
            if (s > 285) {
                throw fail();
            }
            const length = LENGTH_BASE[s - 257] + bits(LENGTH_BITS[s - 257]);
            const d = symbol(distances);
            if (d > 29) {
                throw fail();
            }
            const distance = DISTANCE_BASE[d] + bits(d < 2 ? 0 : (d >> 1) - 1);
            if (distance > written || written + length > size) {
                throw fail();
            }
            for (let i = 0; i < length; i++, written++) {
                out[written] = out[written - distance];
            }
        }
    }
    if (written !== size) {
        throw fail();
    }
    return out.subarray(known.length);
}
