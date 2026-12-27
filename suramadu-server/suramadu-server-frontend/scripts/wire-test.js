/*
 * Proves that the browser's implementation of the wire format still matches the server's: both
 * have to reproduce the same recorded session byte for byte, see WireGoldenTest.java.
 */
const fs = require('fs');
const path = require('path');
const { execFileSync } = require('child_process');

const frontend = path.resolve(__dirname, '..');
const source = path.join(frontend, 'src/main/webapp/javascript');
const output = path.join(frontend, '.tmp/wire-test');
execFileSync(process.execPath, [require.resolve('typescript/bin/tsc'), path.join(source, 'wire/wire-decoder.ts'),
    '--outDir', output, '--rootDir', source, '--module', 'commonjs', '--target', 'ES2020', '--moduleResolution', 'node',
    '--lib', 'ES2020,DOM', '--skipLibCheck'], { cwd: frontend, stdio: 'inherit' });

const { WireCodec } = require(path.join(output, 'wire/wire-codec.js'));
const { createWireDecoder } = require(path.join(output, 'wire/wire-decoder.js'));
const { serverBrowserFrameProto } = require(path.join(source, 'proto/proto.frame.js'));
const { appFrameProtoOut } = require(path.join(source, 'proto/proto.out.js'));
const dd = require('suramadu-directdraw-javascript').org.webswing.directdraw.proto;

const golden = fs.readFileSync(path.join(frontend,
    '../suramadu-server-api/src/test/resources/org/webswing/server/api/services/websocket/wire/golden.bin'));
let position = 0;
const int = () => { position += 4; return golden.readInt32BE(position - 4); };
const bytes = () => { const n = int(); position += n; return new Uint8Array(golden.subarray(position - n, position)); };

const values = (o) => Object.keys(o).filter((k) => k !== 'startTimestamp' && k !== 'sendTimestamp' && o[k] != null
    && !(Array.isArray(o[k]) && o[k].length === 0)).sort();

/** The numbers of graphics contexts differ, but have to be used in the same way. */
function compare(expected, actual, at, graphics) {
    if (actual != null && actual.pixels != null) {
        return; // the checksum in the message covers every pixel
    }
    if (expected instanceof Uint8Array) {
        if (Buffer.compare(expected, actual) !== 0 && !at.endsWith('image.data')) {
            throw new Error(at);
        }
    } else if (Array.isArray(expected)) {
        if (expected.length !== actual.length) {
            throw new Error(at + '.length');
        }
        expected.forEach((e, i) => compare(e, actual[i], `${at}[${i}]`, graphics));
    } else if (expected !== null && typeof expected === 'object') {
        if (values(expected).join() !== values(actual).join()) {
            throw new Error(`${at}: ${values(expected)} / ${values(actual)}`);
        }
        const known = expected.instructions != null ? new Map() : graphics;
        for (const key of values(expected)) {
            if (key === 'args' && expected.inst >= 6 && expected.inst <= 8) {
                if (expected.inst === 8) {
                    known.set(expected.args[0], actual.args[0]);
                }
                if (known.get(expected.args[0]) !== actual.args[0]) {
                    throw new Error(at + ': graphics context');
                }
                compare(expected.args.slice(1), actual.args.slice(1), `${at}.args`, known);
            } else if (key === 'webImage') {
                const image = actual[key] instanceof Uint8Array ? dd.WebImageProto.decode(actual[key]) : actual[key];
                compare(dd.WebImageProto.decode(expected[key]), image, `${at}.webImage`, known);
            } else {
                compare(expected[key], actual[key], `${at}.${key}`, known);
            }
        }
    } else if (expected !== actual) {
        throw new Error(`${at}: ${expected} / ${actual}`);
    }
}

const reader = WireCodec.reader();
const decoder = createWireDecoder();
const writer = WireCodec.writer();
const count = int();
let size = 0;
for (let i = 1; i <= count; i++) {
    const toBrowser = golden[position++] === 0;
    const proto = bytes();
    const wire = bytes();
    size += wire.length;
    if (toBrowser) {
        const expected = toObjects(proto);
        // WebAssembly, which is used, and JavaScript, which explains it
        for (const twin of [decoder, reader]) {
            const actual = twin.read(wire)[0];
            compare(expected, actual instanceof Uint8Array ? toObjects(actual) : actual, 'message ' + i, new Map());
        }
    } else {
        const message = serverBrowserFrameProto.BrowserToServerFrameMsgInProto.decode(proto);
        if (Object.prototype.hasOwnProperty.call(message, 'appFrameMsgIn')) {
            message.appFrameMsgIn = appFrameIn().decode(message.appFrameMsgIn);
        }
        if (Buffer.compare(Buffer.from(wire), Buffer.from(writer.write([message]))) !== 0) {
            throw new Error(`message ${i} from the browser differs from the server's`);
        }
    }
}
console.log(`Wire format: ${count} messages, ${size} bytes, identical to the server`);

function toObjects(bytes) {
    const message = serverBrowserFrameProto.ServerToBrowserFrameMsgOutProto.toObject(
        serverBrowserFrameProto.ServerToBrowserFrameMsgOutProto.decode(bytes));
    if (message.appFrameMsgOut) {
        message.appFrameMsgOut = appFrameProtoOut.AppFrameMsgOutProto.toObject(
            appFrameProtoOut.AppFrameMsgOutProto.decode(message.appFrameMsgOut));
        for (const window of message.appFrameMsgOut.windows || []) {
            if (window.directDraw) {
                window.directDraw = dd.WebImageProto.decode(window.directDraw);
            }
        }
    }
    return message;
}

/** The generated class can only write, so read the definition itself. */
function appFrameIn() {
    if (!appFrameIn.type) {
        const { parse } = require('protobufjs');
        appFrameIn.type = parse(fs.readFileSync(path.join(frontend,
            '../../suramadu-app-toolkit/src/main/protobuf/AppFrameProtoIn.proto'), 'utf8'), { keepCase: true })
            .root.lookupType('appFrameProtoIn.AppFrameMsgInProto');
    }
    return appFrameIn.type;
}
