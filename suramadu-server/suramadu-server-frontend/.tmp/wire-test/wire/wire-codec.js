"use strict";
Object.defineProperty(exports, "__esModule", { value: true });
exports.WireCodec = void 0;
/*
 * Walks through a message and hands every value to the model, together with what is known at this
 * point. Twin of WireCodec.java, which explains the format: keep both in the same order and change
 * them together.
 */
const suramadu_directdraw_javascript_1 = require("suramadu-directdraw-javascript");
const wire_coder_1 = require("./wire-coder");
const wire_model_1 = require("./wire-model");
const wire_schema_1 = require("./wire-schema");
function loadSchema() {
    // tslint:disable-next-line:no-any
    const classes = suramadu_directdraw_javascript_1.org.webswing.directdraw.proto;
    const lines = wire_schema_1.WIRE_SCHEMA.trim().split("\n");
    const result = new Map();
    lines.forEach((line, id) => {
        const name = line.substring(0, line.indexOf("{"));
        const type = classes[name];
        result.set(name, { id, name, fields: [], create: type ? () => new type() : () => ({}) });
    });
    let fieldId = 1;
    lines.forEach((line) => {
        const message = result.get(line.substring(0, line.indexOf("{")));
        const body = line.substring(line.indexOf("{") + 1, line.length - 1);
        message.fields = (body === "" ? [] : body.split(",")).map((part) => {
            const [no, typeText, name] = part.split(" ");
            const repeated = typeText.charAt(typeText.length - 1) === "*";
            const type = repeated ? typeText.substring(0, typeText.length - 1) : typeText;
            const isMessage = type.charAt(0) === ":" || type.charAt(0) === "!";
            return {
                id: fieldId++,
                number: +no,
                type: isMessage ? ":" : type.charAt(0),
                repeated,
                name,
                message: isMessage ? result.get(type.substring(1)) : undefined,
                role: name === "m02" ? 1 /* Role.X */ : name === "m12" ? 2 /* Role.Y */ : name === "points" ? 3 /* Role.POINTS */
                    : name === "startTimestamp" ? 4 /* Role.START_TIMESTAMP */ : name === "sendTimestamp" ? 5 /* Role.SEND_TIMESTAMP */
                        : name === "data" && (message.name === "ImageProto" || message.name === "GlyphProto") ? 6 /* Role.PICTURE */ : 0 /* Role.NONE */
            };
        });
    });
    return result;
}
const SCHEMA = loadSchema();
// Ranges of field numbers for the model; the first belong to the schema
const MASKS = 1000;
const COUNTS = 1100;
const SECOND_COORDINATE = 2100;
const ATTACHMENTS = 3100;
const IMAGES = 3110;
const MORE = 3120;
const FRAME = 3121;
const CONSTANT_ID = 3122;
const CONSTANT_TYPE = 3123;
const OPERATION = 3124;
const UNUSED_CONSTANTS = 3130;
const WIDTH = 3140;
const HEIGHT = 3150;
const FONTS = 3160;
const ARGUMENT_COUNT = 3170;
const HAS_IMAGE = 3190;
const ARGUMENTS = 3210;
const FIELDS = 3340;
const MAX_DEPTH = 64;
const END = 99;
const MAX_OPERATION = 15;
const NEW_CONSTANT = 0x40000000;
const COPY_AREA = 5;
const GRAPHICS_DISPOSE = 6;
const GRAPHICS_SWITCH = 7;
const GRAPHICS_CREATE = 8;
const TRANSFORM_OF_CREATE = ARGUMENTS + GRAPHICS_CREATE * 8 + 1;
const IMAGE = SCHEMA.get("WebImageProto");
const INSTRUCTION = SCHEMA.get("DrawInstructionProto");
const CONSTANT = SCHEMA.get("DrawConstantProto");
const FONT = SCHEMA.get("FontFaceProto");
const TIMESTAMPS = SCHEMA.get("TimestampsMsgInProto");
const TRANSFORM = CONSTANT.fields.findIndex((f) => f.name === "transform");
const POSITIONS = 1 << 16;
const LOOKUP = 1 << 14;
const MOVES = 1 << 12;
/** By their bits, as on the server: 0.0 and -0.0 are different, NaN is equal to itself. */
function isSame(a, b) {
    return (0, wire_model_1.floatToBits)(a) === (0, wire_model_1.floatToBits)(b);
}
function positionHash(x, y, size) {
    return ((0, wire_coder_1.hash)((0, wire_model_1.floatToBits)(x), (0, wire_model_1.floatToBits)(y)) >>> 5) & (size - 1);
}
/** Reads what the server sends, or writes what the browser sends. */
class WireCodec extends wire_model_1.WireModel {
    constructor(writing, root, slotBits, tableBits, maxValues) {
        super(writing, slotBits, tableBits, FIELDS, maxValues);
        this.root = root;
        /** Frames read, or the last one reported to the server. */
        this.frame = 0;
        this.depth = 0;
        this.newestConstant = 0;
        this.operation = 0;
        this.operationBefore = 0;
        // The picture being drawn
        this.constants = [];
        this.graphics = [];
        this.graphicsCount = 0;
        // Where transforms move the origin to
        this.positionId = new Int32Array(POSITIONS);
        this.positionX = new Float32Array(POSITIONS);
        this.positionY = new Float32Array(POSITIONS);
        this.idAtPosition = new Int32Array(LOOKUP);
        this.nextMoveX = new Float32Array(MOVES);
        this.nextMoveY = new Float32Array(MOVES);
        this.hasNextMove = new Uint8Array(MOVES);
        this.lastMove = 0;
        this.x = 0;
        this.y = 0;
        this.expectedX = NaN;
        this.expectedY = NaN;
    }
    /** Everything the browser receives. */
    static reader() {
        return new WireCodec(false, SCHEMA.get("ServerToBrowserFrameMsgOutProto"), 18, 15, 1 << 23);
    }
    /** Everything the browser sends. */
    static writer() {
        return new WireCodec(true, SCHEMA.get("BrowserToServerFrameMsgInProto"), 16, 12, 1 << 18);
    }
    write(messages) {
        this.start(null);
        for (let i = 0; i < messages.length; i++) {
            this.node(this.root, messages[i], 0);
            this.value(MORE, i + 1 < messages.length ? 1 : 0, wire_model_1.SYMBOL);
        }
        this.check();
        return this.finish();
    }
    read(bytes) {
        this.start(bytes);
        const result = [];
        do {
            result.push(this.node(this.root, null, 0));
        } while (this.value(MORE, 0, wire_model_1.SYMBOL) === 1);
        this.check();
        return result;
    }
    // ─── Messages ───────────────────────────────────────────────────────
    node(message, source, parent) {
        if (message === IMAGE) {
            return this.webImage();
        }
        if (++this.depth > MAX_DEPTH) {
            throw new Error("Message is nested too deeply");
        }
        const node = this.writing ? source : message.create();
        const fields = message.fields;
        let mask = 0;
        if (this.writing) {
            for (let i = 0; i < fields.length; i++) {
                const v = node[fields[i].name];
                if (v != null && Object.prototype.hasOwnProperty.call(node, fields[i].name) && !(fields[i].repeated && v.length === 0)) {
                    mask |= 1 << i;
                }
            }
        }
        mask = this.value(MASKS + message.id, mask, wire_model_1.SYMBOL, parent);
        if (fields.length < 32 && mask >>> fields.length !== 0) {
            throw new Error("Damaged message");
        }
        for (let i = 0; i < fields.length; i++) {
            if (((mask >> i) & 1) === 0) {
                continue;
            }
            const field = fields[i];
            if (field.role === 5 /* Role.SEND_TIMESTAMP */) {
                this.timestamps(message, node);
            }
            else if (field.role === 4 /* Role.START_TIMESTAMP */) {
                continue; // together with the other one
            }
            else if (field.repeated) {
                this.keep(node, field, this.repeated(field, node[field.name]));
            }
            else {
                this.keep(node, field, this.field(field, node[field.name], 0));
            }
        }
        this.depth--;
        return node;
    }
    // tslint:disable-next-line:no-any
    keep(node, field, value) {
        if (!this.writing) {
            node[field.name] = value;
        }
    }
    /** The timestamps stay on the server, the browser only says which frame it has drawn. */
    timestamps(message, node) {
        if (message !== TIMESTAMPS) {
            this.frame++;
            node.startTimestamp = "#";
            node.sendTimestamp = "#" + this.frame;
            return;
        }
        const frame = parseInt(node.sendTimestamp.substring(1), 10);
        this.frame += this.value(FRAME, frame - this.frame, wire_model_1.SYMBOL);
    }
    // tslint:disable-next-line:no-any
    repeated(field, source) {
        const count = this.value(COUNTS + field.id, this.writing ? source.length : 0, wire_model_1.NUMBER);
        if (count < 0) {
            throw new Error("Damaged message");
        }
        const result = [];
        for (let i = 0; i < count; i++) {
            const value = this.writing ? source[i] : 0;
            if (field.role === 3 /* Role.POINTS */) {
                const v = this.value((i & 1) === 0 ? field.id : SECOND_COORDINATE + field.id, this.writing ? this.toInt(field, value) : 0, field.type === "f" ? wire_model_1.FLOAT : wire_model_1.NUMBER, Math.min(i, 20));
                result.push(this.fromInt(field, v));
            }
            else {
                result.push(this.field(field, value, Math.min(i, 3)));
            }
        }
        return result;
    }
    // tslint:disable-next-line:no-any
    toInt(field, value) {
        return field.type === "f" ? (0, wire_model_1.floatToBits)(value) : field.type === "t" ? (value ? 1 : 0) : value | 0;
    }
    fromInt(field, value) {
        switch (field.type) {
            case "f":
                return (0, wire_model_1.bitsToFloat)(value);
            case "t":
                return value !== 0;
            case "u":
            case "x":
                return value >>> 0;
            default:
                return value;
        }
    }
    // tslint:disable-next-line:no-any
    field(field, value, context) {
        let kind = wire_model_1.NUMBER;
        switch (field.type) {
            case ":":
                return this.node(field.message, value, field.id);
            case "s":
                return this.text(field.id, this.writing ? "" + value : "");
            case "b":
                return this.bytes(field, value);
            case "f":
                if (this.expectedX === this.expectedX) {
                    if (field.role === 1 /* Role.X */) {
                        this.guessNext((0, wire_model_1.floatToBits)(this.expectedX));
                    }
                    else if (field.role === 2 /* Role.Y */) {
                        this.guessNext((0, wire_model_1.floatToBits)(this.expectedY));
                    }
                }
                kind = wire_model_1.FLOAT;
                break;
            case "x":
                kind = wire_model_1.COLOR;
                break;
            case "t":
            case "e":
                kind = wire_model_1.SYMBOL;
                break;
            default:
                break;
        }
        return this.fromInt(field, this.value(field.id, this.writing ? this.toInt(field, value) : 0, kind, context));
    }
    bytes(field, value) {
        const form = this.value(field.id, this.writing && value.length > 0 ? 1 : 0, wire_model_1.SYMBOL);
        switch (form) {
            case 0:
                return new Uint8Array(0);
            case 1:
                return this.attachment(ATTACHMENTS, value);
            case 2:
                return this.image(IMAGES, null);
            default:
                throw new Error("Damaged message");
        }
    }
    // ─── Drawing: only the server sends it ──────────────────────────────
    webImage() {
        if (++this.depth > MAX_DEPTH) {
            throw new Error("Message is nested too deeply");
        }
        const level = Math.min(this.depth, 9);
        const node = IMAGE.create();
        const { constants, graphics, graphicsCount } = this;
        this.constants = [];
        this.graphics = [];
        this.graphicsCount = 0;
        node.width = this.value(WIDTH + level, 0, wire_model_1.NUMBER) >>> 0;
        node.height = this.value(HEIGHT + level, 0, wire_model_1.NUMBER) >>> 0;
        const fontCount = this.value(FONTS, 0, wire_model_1.SYMBOL);
        for (let i = 0; i < fontCount; i++) {
            node.fontFaces.push(this.node(FONT, null, 1));
        }
        this.operation = 0;
        this.operationBefore = 0;
        for (let next = this.instruction(); next != null; next = this.instruction()) {
            node.instructions.push(next);
        }
        this.define(this.value(UNUSED_CONSTANTS, 0, wire_model_1.SYMBOL), 0);
        node.constants = this.constants;
        this.constants = constants;
        this.graphics = graphics;
        this.graphicsCount = graphicsCount;
        this.depth--;
        return node;
    }
    /** @return null at the end of the picture */
    instruction() {
        const op = this.value(OPERATION, 0, wire_model_1.SYMBOL, this.operation * 16 + this.operationBefore);
        if (op === END) {
            return null;
        }
        if (op < 0 || op >= MAX_OPERATION) {
            throw new Error("Unknown drawing operation " + op);
        }
        this.operationBefore = this.operation;
        this.operation = op;
        const node = INSTRUCTION.create();
        node.inst = op;
        const count = this.value(ARGUMENT_COUNT + op, 0, wire_model_1.SYMBOL);
        for (let i = 0; i < count; i++) {
            const field = ARGUMENTS + op * 8 + Math.min(i, 7);
            if (i === 0 && op >= GRAPHICS_DISPOSE && op <= GRAPHICS_CREATE) {
                node.args.push(this.graphicsNumber(op, field));
            }
            else if (op === COPY_AREA) {
                node.args.push(this.value(field, 0, wire_model_1.NUMBER) >>> 0);
            }
            else {
                node.args.push(this.reference(field));
            }
        }
        if (this.value(HAS_IMAGE + op, 0, wire_model_1.SYMBOL) === 1) {
            const before = this.operationBefore;
            node.webImage = this.webImage();
            this.operation = op;
            this.operationBefore = before;
        }
        return node;
    }
    /** The number of a graphics context: its place among the open ones, the last used first. */
    graphicsNumber(op, field) {
        if (op === GRAPHICS_CREATE) {
            this.graphics.unshift(++this.graphicsCount);
            return this.graphicsCount;
        }
        const place = this.value(field, 0, wire_model_1.SYMBOL);
        if (place < 0 || place >= this.graphics.length) {
            return 0; // never created: ignored, as it is with Protobuf
        }
        const id = this.graphics.splice(place, 1)[0];
        if (op === GRAPHICS_SWITCH) {
            this.graphics.unshift(id);
        }
        return id;
    }
    /** A drawing constant, which is defined here when it is used for the first time. */
    reference(field) {
        this.expectedX = NaN;
        if (field === TRANSFORM_OF_CREATE && this.hasNextMove[this.lastMove] === 1) {
            this.expectedX = Math.fround(this.x + this.nextMoveX[this.lastMove]);
            this.expectedY = Math.fround(this.y + this.nextMoveY[this.lastMove]);
            const known = this.idAtPosition[positionHash(this.expectedX, this.expectedY, LOOKUP)];
            const p = known & (POSITIONS - 1);
            this.guessNext(known !== 0 && this.positionId[p] === known && isSame(this.positionX[p], this.expectedX)
                && isSame(this.positionY[p], this.expectedY) ? known : NEW_CONSTANT);
        }
        let result = this.value(field, 0, wire_model_1.REFERENCE);
        if (result >= NEW_CONSTANT) {
            this.define(result - NEW_CONSTANT + 1, field);
            result = this.constants[this.constants.length - 1].id;
        }
        if (field === TRANSFORM_OF_CREATE) {
            this.moveTo(result);
        }
        return result;
    }
    moveTo(transform) {
        const p = transform & (POSITIONS - 1);
        if (transform === 0 || this.positionId[p] !== transform) {
            this.column = 0;
            return;
        }
        const moveX = Math.fround(this.positionX[p] - this.x);
        const moveY = Math.fround(this.positionY[p] - this.y);
        this.nextMoveX[this.lastMove] = moveX;
        this.nextMoveY[this.lastMove] = moveY;
        this.hasNextMove[this.lastMove] = 1;
        this.lastMove = positionHash(moveX, moveY, MOVES);
        this.x = this.positionX[p];
        this.y = this.positionY[p];
        this.column = (Math.max(-1e6, Math.min(1e6, this.x)) | 0) * 31 + 7;
    }
    define(count, usedBy) {
        if (count < 0) {
            throw new Error("Damaged message");
        }
        for (let i = count; i > 0; i--) {
            this.constants.push(this.constant(i === 1 ? usedBy : 0));
        }
    }
    constant(usedBy) {
        const node = CONSTANT.create();
        node.id = (this.newestConstant + 1 + this.value(CONSTANT_ID, 0, wire_model_1.NUMBER)) | 0;
        this.newestConstant = node.id;
        const type = this.value(CONSTANT_TYPE, 0, wire_model_1.SYMBOL, usedBy);
        if (type < 0 || type >= CONSTANT.fields.length) {
            throw new Error("Damaged message");
        }
        const field = CONSTANT.fields[type];
        if (type > 0) {
            node[field.name] = this.field(field, null, 0);
        }
        this.rememberPosition(node.id, type === TRANSFORM ? node.transform : null);
        return node;
    }
    rememberPosition(id, transform) {
        const p = id & (POSITIONS - 1);
        this.positionId[p] = 0;
        if (transform == null) {
            return;
        }
        const has = (name) => Object.prototype.hasOwnProperty.call(transform, name);
        if (has("m00") || has("m10") || has("m01") || has("m11")) {
            return; // more than a move
        }
        this.positionId[p] = id;
        this.positionX[p] = transform.m02;
        this.positionY[p] = transform.m12;
        this.idAtPosition[positionHash(this.positionX[p], this.positionY[p], LOOKUP)] = id;
    }
}
exports.WireCodec = WireCodec;
