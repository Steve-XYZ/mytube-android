"""Paired APK trials. Only for the disposable x86_64 API 34 workflow."""
import csv
import io
import os
from pathlib import Path
import re
import subprocess
import time
import xml.etree.ElementTree as ET

pkg = "com.mytube.android.dev"
app = "com.mytube.android"
bench = f"{app}.bench"
browser = f"{app}.ui.browser.BrowserRuntimeTest"
work = Path(os.environ["RUNNER_TEMP"])


def adb(*args):
    return subprocess.check_output(["adb", *args], timeout=180, text=True).strip()


def shell(*args):
    return adb("shell", *args)


def test(*names):
    output = shell("am", "instrument", "-w", "-e", "ephemeral", "true", "-e", "class",
                   ",".join(names), pkg + ".test/androidx.test.runner.AndroidJUnitRunner")
    print(output, flush=True)
    return bool(re.search(r"OK \([1-9]\d* tests?\)", output))


def start(mode, *flags):
    report = shell("am", "start", "-W", *flags, "-a", "android.intent.action.MAIN",
                   "-c", "android.intent.category.LAUNCHER", "-n", f"{pkg}/{app}.MainActivity")
    print("LAUNCH", mode, " ".join(report.splitlines()))
    assert "Status: ok" in report
    time.sleep(1.3)


def tap_frames():
    # No instrumentation or readback during these taps. Read only Android's frame counters.
    shell("uiautomator", "dump", "/sdcard/home.xml")
    root = ET.fromstring(adb("exec-out", "cat", "/sdcard/home.xml"))
    points = []
    for name in ["Downloads", "Library", "Settings", "Browser"]:
        bounds = [list(map(int, re.findall(r"\d+", node.get("bounds"))))
                  for node in root.iter("node") if node.get("text") == name and node.get("package") == pkg]
        x1, y1, x2, y2 = max(bounds, key=lambda b: b[3])
        points.append((str((x1 + x2) // 2), str((y1 + y2) // 2)))
    shell("dumpsys", "gfxinfo", pkg, "reset")
    for x, y in points * 2:
        shell("input", "tap", x, y)
        time.sleep(1.6)
    report = shell("dumpsys", "gfxinfo", pkg, "framestats")
    for line in dict.fromkeys(report.splitlines()):
        if line.startswith(("Total frames rendered:", "Janky frames:", "50th percentile:", "95th percentile:")):
            print(line)
    # HWUI keeps only its last ~120 frames. Preserve the denominator and avoid
    # presenting this sample as all taps. CPU work here is elapsed wall time.
    for block in report.split("---PROFILEDATA---")[1::2]:
        rows = csv.DictReader(io.StringIO(block.strip()))
        values = []
        for row in rows:
            if row.get("Flags") != "0":
                continue
            def elapsed(a, b):
                return (int(row.get(b, 0)) - int(row.get(a, 0))) // 1000
            values.append([elapsed("HandleInputStart", "SyncQueued"),
                           elapsed("PerformTraversalsStart", "DrawStart"),
                           elapsed("SyncQueued", "SwapBuffersCompleted"),
                           elapsed("IntendedVsync", "FrameCompleted"),
                           # Fence wait after swap, not GPU execution time. Zero
                           # or absent timestamps are unavailable on some drivers.
                           elapsed("SwapBuffersCompleted", "GpuCompleted")
                           if int(row.get("GpuCompleted", 0)) > 0 and
                           int(row.get("SwapBuffersCompleted", 0)) > 0 else -1])
        if values:
            print("US input_to_sync,layout,sync_to_swap,total,fence", values, flush=True)


assert shell("getprop", "ro.kernel.qemu") == "1" and shell("getprop", "ro.build.version.sdk") == "34"
passed = True
for i, build in enumerate(["base", "head", "head", "base", "base", "head"]):
    print("TRIAL", i + 1, build, flush=True)
    # Final pair exercises a real version increment. Earlier pairs use equal
    # version codes so -r can alternate builds without any downgrade flags.
    apk = "upgrade" if i == 5 else build
    assert adb("install", "-r", "-t", str(work / f"{apk}.apk")).endswith("Success")
    code = 12 if i == 5 else 10
    assert f"versionCode={code} " in shell("dumpsys", "package", pkg)
    print("Installed code", code)
    if not i:
        assert adb("install", "-r", "-t", str(work / "tests.apk")).endswith("Success")
    compiled = shell("cmd", "package", "compile", "-m", "speed", "-f", pkg)
    print("compile", compiled)
    assert "Success" in compiled
    assert test(bench + (".PrepareState#seed" if not i else ".PrepareState#verify"))
    adb("logcat", "-c")
    shell("am", "force-stop", pkg)
    start("cold")
    shell("input", "keyevent", "KEYCODE_HOME")
    time.sleep(1)
    start("resume")
    start("recreate", "-f", "0x10008000")
    tap_frames()
    shell("am", "force-stop", pkg)
    passed &= test(bench + ".TabLatencyTest", bench + ".QueueTrial",
                   browser + "#offlineAccountReturnsToHomeAndSignsOutInAnotherProcess",
                   browser + "#blockedNetworkShowsRecoveryAndRetryUsesTheSameTab")
    print(adb("logcat", "-d", "-s", "MyTubeBench:I", "AndroidRuntime:E"), flush=True)
assert test(bench + ".PrepareState#verify") and passed
