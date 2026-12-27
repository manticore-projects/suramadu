import { ModuleDef } from "./suramadu-inject";

export const pingInjectable = {
    cfg: 'webswing.config' as const,
    sendPing: 'socket.sendPing' as const,
    showWarning: 'dialog.showNetworkBar' as const,
    hideWarning: 'dialog.hideNetworkBar' as const,
    dialogContent: 'dialog.content' as const
}

export interface IPingService {
    'ping.mutePingWarning': (severity: number) => void,
    'ping.start': () => void,
    'ping.dispose': () => void,
    'ping.pong': (ping: number) => void
}

/** What became of a ping. */
interface IPingResult {
    timeout?: boolean;
    latency: number;
}

/**
 * Measures the round trip to the server over the connection of the session, and warns if it is slow
 * or gone. A ping is overdue when the next one is due.
 */
export class PingModule extends ModuleDef<typeof pingInjectable, IPingService> {
    private intervalHandle?: number | null;
    private results: IPingResult[] = [];
    private lastPing = 0;
    private sentAt = 0;
    private answered = true;
    private latency?: number;
    private severity?: number;
    private mute?: number;
    private count = 6;
    private interval = 5
    private maxLatency = 500
    private notifyIf = 3;

    public ready = () => {
        const params = this.api.cfg.pingParams;
        if (params != null) {
            this.count = params.count || this.count;
            this.interval = params.interval || this.interval;
            this.maxLatency = params.maxLatency || this.maxLatency;
            this.notifyIf = params.notifyIf || this.notifyIf;
        }
    };

    public provides() {
        return {
            'ping.mutePingWarning': this.mutePingWarning,
            'ping.start': this.start,
            'ping.dispose': this.dispose,
            'ping.pong': this.pong
        }
    }

    public mutePingWarning(severity: number) {
        this.mute = severity;
    }

    public start() {
        if (this.intervalHandle == null) {
            this.mute = 0;
            this.results = [];
            this.answered = true;
            this.latency = undefined;
            this.intervalHandle = setInterval(() => this.ping(), this.interval * 1000);
        }
    }

    public dispose() {
        if (this.intervalHandle != null) {
            clearInterval(this.intervalHandle);
            this.intervalHandle = null;
        }
    }

    public pong(ping: number) {
        if (ping !== this.lastPing || this.answered) {
            return; // overdue
        }
        this.answered = true;
        this.latency = Math.round(performance.now() - this.sentAt);
        // first success after offline status - clear pings
        if (this.severity === 2) {
            this.results = [];
        }
        this.add({ latency: this.latency });
    }

    private ping() {
        if (!this.answered) {
            this.add({ timeout: true, latency: this.interval * 1000 });
        }
        this.lastPing++;
        this.answered = false;
        this.sentAt = performance.now();
        // the server gets the latency with the next ping, which saves a message
        this.api.sendPing(this.lastPing, this.latency);
        this.latency = undefined;
    }

    private add(result: IPingResult) {
        this.results.push(result);
        if (this.results.length > this.count) {
            this.results.shift();
        }
        this.evaluateNetworkStatus();
    }

    private evaluateNetworkStatus() {
        let msg = null;
        let warns = 0;
        let fails = 0;
        for (const result of this.results) {
            if (result.timeout) {
                warns++;
                fails++;
            } else if (result.latency > this.maxLatency) {
                warns++;
            }
        }
        if (fails === this.count) {
            msg = this.api.dialogContent.networkOfflineWarningDialog;
            this.severity = 2;
        } else if (warns >= this.notifyIf) {
            msg = this.api.dialogContent.networkSlowWarningDialog;
            this.severity = 1;
        } else {
            this.severity = 0;
        }

        if (msg != null && this.severity !== this.mute) {
            this.api.showWarning(msg)
        } else {
            this.api.hideWarning();
        }
    }

}
