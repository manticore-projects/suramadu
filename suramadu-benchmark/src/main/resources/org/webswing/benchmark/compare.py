#!/usr/bin/env python3
"""Run the benchmark several times for two or more addresses and compare the session summaries.

Usage: compare.py --log <server log> [--runs 3] [--browser <command>] [--fresh] name=url ...

Example:
  ./compare.py --log ~/suramadu/logs/webswing.log --browser firefox \\
      protobuf='http://localhost:8080/benchmark/?args=WORKFLOW&wire=false' \\
      wire='http://localhost:8080/benchmark/?args=WORKFLOW&wire=true'

To compare two builds of the server, keep the results in a file and change the WAR in between:
  ./compare.py --log <server log> --results b.json old='http://localhost:8080/benchmark/'
  ./compare.py --log <server log> --results b.json new='http://localhost:8080/benchmark/'

The addresses are run in turns (A B A B ..), so that a server getting warmer or a busy moment does
not favour one of them. One run before the first one is not counted: it warms up the server and
fills the font cache of the browser. With --fresh every run starts with an empty browser profile
instead, like a first visit.

The browser runs in a profile of its own with a window of 1600x1000 and is closed after each run.
The script stops as soon as something is not comparable: another scene, a session that ends too
early or a server without the wire format. The numbers are those of the line "Session summary" in the server log.
"""
import argparse
import json
import os
import re
import shutil
import statistics
import subprocess
import sys
import tempfile
import time

FIREFOX_PREFS = '''user_pref("layout.css.devPixelsPerPx", "1.0");
user_pref("browser.sessionstore.resume_from_crash", false);
user_pref("browser.shell.checkDefaultBrowser", false);
user_pref("browser.aboutwelcome.enabled", false);
user_pref("datareporting.policy.dataSubmissionEnabled", false);
'''
# name and pattern in the summary
VALUES = [
    ("compressed", r"\| sent: .*?compressed=([\d.]+)(KB|MB)"),
    ("raw", r"\| sent: .*? raw=([\d.]+)(KB|MB)"),
    ("frames", r" frames=(\d+)()"),
    ("messages", r"\| sent: messages=(\d+)()"),
    ("fonts", r"fonts: .*?compressed=([\d.]+)(KB|MB)"),
    ("received", r"received: messages=\d+ raw=([\d.]+)(KB|MB)"),
]
TIMES = ["total", "build", "network", "browser"]


def parse(line):
    result = {}
    for name, pattern in VALUES:
        match = re.search(pattern, line)
        if match:
            value = float(match.group(1)) * (1000 if match.group(2) == "MB" else 1)
            result[name + (" KB" if match.group(2) else "")] = value
    for name in TIMES:
        match = re.search(r"\b%s=(\d+)/(\d+)/(\d+)" % name, line)
        if match:
            result[name + " median ms"] = float(match.group(1))
            result[name + " p95 ms"] = float(match.group(2))
    return result


def browser_command(browser, profile, url):
    if "firefox" in os.path.basename(browser):
        os.makedirs(profile, exist_ok=True)
        with open(os.path.join(profile, "user.js"), "w") as f:
            f.write(FIREFOX_PREFS)
        return [browser, "--profile", profile, "--new-instance", "--width", "1600", "--height",
                "1000", url]
    return [browser, "--user-data-dir=" + profile, "--no-first-run", "--disable-extensions",
            "--force-device-scale-factor=1", "--window-position=0,0", "--window-size=1600,1000",
            "--new-window", url]


def close_browser(process, profile):
    """Stops everything that uses the profile, since the command often only starts the browser."""
    for signal in ("-TERM", "-KILL"):
        for _ in range(50):
            process.poll()
            if subprocess.run(["pgrep", "-f", "--", profile], stdout=subprocess.DEVNULL).returncode:
                return
            subprocess.run(["pkill", signal, "-f", "--", profile])
            time.sleep(0.2)
    sys.exit("The browser with the profile %s does not close" % profile)


def started_at(line):
    """The id of a session ends with the time of its start."""
    match = re.search(r"Session summary \[[^\]]*_(\d{13})\]", line)
    return int(match.group(1)) / 1000 if match else 0


def check(line, url, aborted):
    if aborted:
        sys.exit("The session ended before the benchmark was done:\n" + line)
    if "wire=true" in url and "format=wire" not in line:
        sys.exit("This session did not use the wire format, so there is nothing to compare. "
                 "Does the page allow WebAssembly?")
    if "wire=false" in url and "format=protobuf" not in line:
        sys.exit("This session used the wire format, so there is nothing to compare.")


def run(options, profile, url):
    path = re.sub(r"^\w+://[^/]*|/?([?#].*)?$", "", url)
    scenes = re.search(r"[?&]args=([\w,]+)", url)
    first_scene = scenes.group(1).split(",")[0] if scenes else None
    with open(options.log, errors="replace") as log:
        log.seek(0, os.SEEK_END)
        command = browser_command(options.browser, profile, url)
        command[-1:-1] = options.browser_args.split()
        start = time.time()
        process = subprocess.Popen(command, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        try:
            end = start + options.timeout
            line = ""
            scene = done = None
            while time.time() < end:
                line += log.readline()
                if not line.endswith("\n"):
                    if done and time.time() - done > 20:
                        sys.exit("The benchmark is done, but the application does not exit. "
                                 "Is there an old suramadu-benchmark jar in its class path?")
                    time.sleep(0.2)
                    continue
                match = re.search(r"BENCHMARK SCENE (\w+) START", line)
                if match and scene is None:
                    scene = match.group(1)
                    if first_scene not in (None, "ALL", scene):
                        sys.exit("The application runs the scene %s instead of %s. Is there an old "
                                 "suramadu-benchmark jar in its class path, or is "
                                 '"args" : "${customArgs}" missing in the configuration?'
                                 % (scene, first_scene))
                if "BENCHMARK DONE" in line:
                    done = time.time()
                # sessions of other windows have started earlier
                if ("Session summary" in line and "app=" + path + " " in line
                        and started_at(line) > start - 1):
                    # the output of the application is not in every log
                    check(line, url, scene and not done)
                    return line
                line = ""
            sys.exit("No summary of a session of %s in %s within %d s. An old suramadu-benchmark jar "
                     "does not exit at the end." % (path, options.log, options.timeout))
        finally:
            close_browser(process, profile)


def main():
    parser = argparse.ArgumentParser(description=__doc__,
                                     formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--log", required=True, help="log file of the server")
    parser.add_argument("--runs", type=int, default=3, help="counted runs of each address")
    parser.add_argument("--browser", default="firefox", help="firefox, chromium or a path")
    parser.add_argument("--browser-args", default="", help="further arguments for the browser")
    parser.add_argument("--fresh", action="store_true", help="empty browser profile for each run")
    parser.add_argument("--timeout", type=int, default=300, help="seconds for one run")
    parser.add_argument("--results", help="file to add the results to; all of them are compared")
    parser.add_argument("address", nargs="+", metavar="name=url")
    options = parser.parse_args()
    variants = [a.split("=", 1) for a in options.address]
    if any(len(v) != 2 or "://" not in v[1] for v in variants):
        parser.error("addresses have to be given as name=url")

    if subprocess.run(["pgrep", "-f", "org.webswing.benchmark.Benchmark"],
                      stdout=subprocess.DEVNULL).returncode == 0:
        print("Warning: a benchmark is still running and will disturb the measurement")
    profile = tempfile.mkdtemp(prefix="suramadu-bench-")
    earlier = {}
    if options.results and os.path.exists(options.results):
        with open(options.results) as f:
            earlier = json.load(f)
    results = {name: [] for name, _ in variants}
    try:
        rounds = range(options.runs) if options.fresh else range(-1, options.runs)
        for i in rounds:
            for name, url in variants if i >= 0 else variants[:1]:
                if options.fresh:
                    shutil.rmtree(profile, ignore_errors=True)
                line = run(options, profile, url)
                if i >= 0:
                    results[name].append(parse(line))
                print("%s %s: %s" % ("warm-up" if i < 0 else "run %d" % (i + 1), name,
                                     line[line.find("duration="):].strip()), flush=True)
    finally:
        shutil.rmtree(profile, ignore_errors=True)
    results = {**earlier, **results}  # a name that is run again replaces the earlier results
    if options.results:
        with open(options.results, "w") as f:
            json.dump(results, f, indent=1)
    report(list(results), results)
    warn_if_different(list(results), results)


def warn_if_different(names, results):
    """Fixed steps give nearly the same number of frames. If not, something else was running."""
    frames = [r["frames"] for name in names for r in results[name]]
    if max(frames) > 1.2 * min(frames):
        print("\nWARNING: between %d and %d frames, the runs did not do the same work. "
              "The comparison is meaningless." % (min(frames), max(frames)))


def report(names, results):
    """The middle of the runs, the spread shows whether a difference means something."""
    print("\n%-20s" % "median (min..max)" + "".join("%28s" % n for n in names))
    for key in results[names[0]][0]:
        row = "%-20s" % key
        first = None
        for name in names:
            values = [r[key] for r in results[name] if key in r]
            if not values:
                row += "%28s" % "-"
                continue
            middle = statistics.median(values)
            text = "%.6g (%.6g..%.6g)" % (middle, min(values), max(values))
            if first is None:
                first = middle
            elif first:
                text += " %4.0f%%" % (100 * middle / first)
            row += "%28s" % text
        print(row)


if __name__ == "__main__":
    main()
