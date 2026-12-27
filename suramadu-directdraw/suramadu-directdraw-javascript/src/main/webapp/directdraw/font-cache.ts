/**
 * Keeps the application's fonts in the browser between sessions (IndexedDB).
 *
 * All cached fonts are read into memory BEFORE the browser tells the application which ones it
 * during the session, and nobody has to ask for a missing font later.
 *
 * Every failure (private window, storage blocked or full, old browser) only means that the fonts
 * are transferred again.
 */

const DB_NAME = "suramadu-fonts";
const STORE = "fonts";
const MAX_BYTES = 32 * 1024 * 1024;
const MAX_AGE_MS = 90 * 24 * 3600 * 1000;
const DAY_MS = 24 * 3600 * 1000;
/** A blocked or slow storage must not delay the start of the application noticeably. */
const LOAD_TIMEOUT_MS = 500;

interface IFontRecord {
    hash: string;
    data: Uint8Array;
    used: number;
}

export class FontCache {

    private static fonts: Map<string, IFontRecord> = new Map();
    private static loading: Promise<void> | null = null;

    /** Reads the cached fonts; never rejects. */
    public static load(): Promise<void> {
        if (FontCache.loading == null) {
            const timeout = new Promise<void>((resolve) => setTimeout(resolve, LOAD_TIMEOUT_MS));
            const read = FontCache.readAll().catch((e) => {
                console.info("Font cache not available: " + e);
            });
            FontCache.loading = Promise.race([read, timeout]);
        }
        return FontCache.loading;
    }

    /** Hashes of all fonts that need not be transferred. */
    public static hashes(): string[] {
        return Array.from(FontCache.fonts.keys());
    }

    public static get(hash: string): Uint8Array | null {
        const font = FontCache.fonts.get(hash);
        if (font == null) {
            return null;
        }
        const now = Date.now();
        if (now - font.used > DAY_MS) {
            font.used = now;
            FontCache.write(font);
        }
        return font.data;
    }

    /** @param data is kept, so it must not be a view into a message buffer */
    public static put(hash: string, data: Uint8Array): void {
        if (FontCache.fonts.has(hash) || data.length > MAX_BYTES) {
            return;
        }
        const font = { hash, data, used: Date.now() };
        FontCache.fonts.set(hash, font);
        FontCache.write(font);
    }

    private static open(): Promise<IDBDatabase> {
        return new Promise((resolve, reject) => {
            const request = indexedDB.open(DB_NAME, 1); // throws where storage is forbidden
            request.onupgradeneeded = () => request.result.createObjectStore(STORE, { keyPath: "hash" });
            request.onsuccess = () => resolve(request.result);
            request.onerror = () => reject(request.error);
        });
    }

    private static async readAll(): Promise<void> {
        const db = await FontCache.open();
        try {
            const all = await new Promise<IFontRecord[]>((resolve, reject) => {
                const request = db.transaction(STORE).objectStore(STORE).getAll();
                request.onsuccess = () => resolve(request.result);
                request.onerror = () => reject(request.error);
            });
            all.sort((a, b) => b.used - a.used);
            const oldest = Date.now() - MAX_AGE_MS;
            const outdated: string[] = [];
            let size = 0;
            for (const font of all) {
                size += font.data.length;
                if (size > MAX_BYTES || font.used < oldest) {
                    outdated.push(font.hash);
                } else if (!FontCache.fonts.has(font.hash)) {
                    FontCache.fonts.set(font.hash, font);
                }
            }
            if (outdated.length > 0) {
                const store = db.transaction(STORE, "readwrite").objectStore(STORE);
                outdated.forEach((hash) => store.delete(hash));
            }
        } finally {
            db.close(); // waits for running transactions
        }
    }

    private static write(font: IFontRecord): void {
        FontCache.open().then((db) => {
            const transaction = db.transaction(STORE, "readwrite");
            transaction.onabort = () => console.info("Font not cached: " + transaction.error);
            transaction.objectStore(STORE).put(font);
            db.close();
        }).catch((e) => console.info("Font not cached: " + e));
    }
}
