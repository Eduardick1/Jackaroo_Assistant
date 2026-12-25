"""Run local WePlay regression frames in a separate app's private storage."""
import argparse
import base64
import csv
import hashlib
import io
import json
import pathlib
import re
import subprocess
import sys
import tarfile
from datetime import datetime

PACKAGE = "com.jackaroo.screencatch.replay"
ROOT = pathlib.Path(__file__).resolve().parents[1]
APK = ROOT / "app/build/outputs/apk/debug/app-debug.apk"
FRAMES = sorted(path for path in (ROOT / "model-lab/screenshots").iterdir()
                if path.suffix.lower() in (".jpg", ".png"))
SERIAL = None


def adb_command(*args):
    command = ["adb"]
    if SERIAL:
        command += ["-s", SERIAL]
    return command + list(args)


def adb(*args, **kwargs):
    return subprocess.run(adb_command(*args), check=True, **kwargs)


def pull_rotation_artifacts(relative, output):
    if not re.fullmatch(r"files/(rotation|discard|ten-banner|unavailable(?:-sweep|-landing)?)-[0-9]+", relative):
        raise RuntimeError(f"Invalid replay artifact path: {relative}")
    archive = adb("exec-out", "run-as", PACKAGE, "tar", "-C", relative, "-cf", "-", ".",
                  capture_output=True).stdout
    count = 0
    with tarfile.open(fileobj=io.BytesIO(archive)) as files:
        for member in files:
            if member.isdir():
                continue
            name = member.name.removeprefix("./")
            if not member.isfile() or not re.fullmatch(r"[A-Za-z0-9_.-]+", name):
                raise RuntimeError(f"Invalid replay artifact: {member.name}")
            with files.extractfile(member) as source:
                (output / name).write_bytes(source.read())
            count += 1
    print(f"Saved {count} replay artifacts to {output}", flush=True)


def discard_inputs(output):
    """Build inputs from human labels, never from the reader being tested."""
    golden_root = ROOT / "model-lab/screenshots/discard-all"
    golden = json.loads((golden_root / "manifest.json").read_text(encoding="utf-8"))
    investigation = json.loads((ROOT / "app/build/discard-investigation-20261222/manifest.json")
                               .read_text(encoding="utf-8"))
    source_frames = investigation["frames"]
    if len(FRAMES) != 52 or len(source_frames) != 42 or len(golden["frames"]) != 9:
        raise RuntimeError("Discard replay requires unchanged 52 originals, 42 weekly frames and 9 goldens")
    inputs = []
    week = []
    source_by_name = {}
    for frame in source_frames:
        path = pathlib.Path(frame["local"])
        if not path.is_file() or hashlib.sha256(path.read_bytes()).hexdigest() != frame["sha256"]:
            raise RuntimeError(f"Missing or changed weekly fixture: {path}")
        relative = "week/" + path.name
        inputs.append((path, "files/discard-all/" + relative))
        week.append({"file": relative, "button": frame["button"]})
        source_by_name[path.name] = frame
    if sum(frame["button"] for frame in week) != 5:
        raise RuntimeError("Weekly button labels must contain exactly five positives")
    for frame in golden["frames"]:
        path = golden_root / frame["file"]
        digest = hashlib.sha256(path.read_bytes()).hexdigest()
        if digest != frame["sha256"] or source_by_name[path.name]["sha256"] != digest:
            raise RuntimeError(f"Missing or changed golden fixture: {path}")
        frame["file"] = "week/" + path.name
    manifest = {"golden": golden["frames"], "week": week, "originals": [path.name for path in FRAMES]}
    path = output / "input-manifest.json"
    path.write_text(json.dumps(manifest, ensure_ascii=False, indent=2), encoding="utf-8")
    inputs.append((path, "files/discard-all/manifest.json"))
    return inputs


def stage_input(path, relative, reuse):
    if not re.fullmatch(r"[A-Za-z0-9_./-]+", relative) or ".." in relative.split("/"):
        raise ValueError(relative)
    if not reuse:
        parent = pathlib.PurePosixPath(relative).parent.as_posix()
        if parent != ".":
            adb("shell", "run-as", PACKAGE, "mkdir", "-p", parent)
        # Text transport avoids Windows adb treating 0x1a as EOF on stdin.
        adb("shell", "-T", f"run-as {PACKAGE} sh -c 'base64 -d > {relative}'",
            input=base64.b64encode(path.read_bytes()))
    remote = adb("shell", "run-as", PACKAGE, "sha256sum", relative,
                 capture_output=True, text=True).stdout.split()[0]
    if remote != hashlib.sha256(path.read_bytes()).hexdigest():
        raise RuntimeError(f"Bad replay input: {relative}")


def unavailable_inputs(output):
    source = ROOT / "model-lab/screenshots/unavailable-discard"
    manifest = json.loads((source / "pull-manifest.json").read_text(encoding="utf-8"))
    names = {f"raw/Screenshot_20261224_{time}_WePlay.jpg" for time in
             ("195255", "195311", "195317", "195340", "195606")}
    if len(manifest["frames"]) != 5 or {row["file"] for row in manifest["frames"]} != names:
        raise RuntimeError("Unavailable-card replay requires the five verified phone screenshots")
    inputs = []
    for row in manifest["frames"]:
        path = source / row["file"]
        if hashlib.sha256(path.read_bytes()).hexdigest() != row["sha256"]:
            raise RuntimeError(f"Changed unavailable-card fixture: {path}")
        inputs.append((path, "files/unavailable/" + row["file"]))
    (output / "input-manifest.json").write_text(json.dumps(manifest, indent=2), encoding="utf-8")
    return inputs


def ten_banner_inputs(output):
    """Use human labels and phone-verified hashes; preserve the ordinary fixture inventory."""
    source = ROOT / "model-lab/screenshots/ten-discard"
    labels = json.loads((source / "manifest.json").read_text(encoding="utf-8"))
    if len(labels["frames"]) != 43 or len(labels["originals"]) != 52 or len(FRAMES) != 52:
        raise RuntimeError("Ten banner replay requires 43 weekly and 52 unchanged original fixtures")
    if sum(f["ten_discard_banner"] for f in labels["frames"]) != 7:
        raise RuntimeError("Ten banner replay requires exactly seven human-labelled weekly positives")
    if sum(f["ten_discard_banner"] for f in labels["originals"]) != 1:
        raise RuntimeError("Ten banner replay requires one human-labelled original positive")
    by_name = {path.name: path for path in FRAMES}
    if set(by_name) != {entry["file"] for entry in labels["originals"]}:
        raise RuntimeError("Original fixture inventory changed")
    inputs = []
    week = []
    for frame in labels["frames"]:
        path = source / frame["file"]
        if source.resolve() not in path.resolve().parents or not path.is_file():
            raise RuntimeError(f"Invalid ten banner fixture: {path}")
        if hashlib.sha256(path.read_bytes()).hexdigest() != frame["sha256"]:
            raise RuntimeError(f"Changed ten banner fixture: {path}")
        relative = "week/" + path.name
        inputs.append((path, "files/ten-banner/" + relative))
        week.append({**frame, "file": relative})
    for frame in labels["originals"]:
        if hashlib.sha256(by_name[frame["file"]].read_bytes()).hexdigest() != frame["sha256"]:
            raise RuntimeError(f"Changed ordinary fixture: {frame['file']}")
    manifest = {"week": week, "originals": labels["originals"], "center_rois": labels["center_rois"],
                "evidence": labels.get("evidence", "Saved stills; transitions are synthetic.")}
    path = output / "input-manifest.json"
    path.write_text(json.dumps(manifest, ensure_ascii=False, indent=2), encoding="utf-8")
    inputs.append((path, "files/ten-banner/manifest.json"))
    return inputs


def verify_ten_banner_artifacts(output):
    with (output / "detector.csv").open(encoding="utf-8", newline="") as source:
        detections = list(csv.DictReader(source))
    if len(detections) != 95 * 3:
        raise RuntimeError(f"Expected 285 detector rows, got {len(detections)}")
    manifest = json.loads((output / "input-manifest.json").read_text(encoding="utf-8"))
    expected_cases = {(entry["file"], roi) for entry in manifest["week"] for roi in manifest["center_rois"]}
    expected_cases |= {("original/" + entry["file"], roi) for entry in manifest["originals"]
                       for roi in manifest["center_rois"]}
    if {(row["fixture"], row["roi"]) for row in detections} != expected_cases:
        raise RuntimeError("Ten banner detector matrix is missing or duplicating a fixture/ROI")
    for row in detections:
        if ((row["expectedBanner"] == "true" and row["actualBanner"] != "true") or
                (row["expectedBanner"] == "false" and row["actualBanner"] == "true")):
            raise RuntimeError(f"Wrong ten banner detector result: {row}")
    with (output / "readings.csv").open(encoding="utf-8", newline="") as source:
        readings = list(csv.DictReader(source))
    if len(readings) != 7 * 3:
        raise RuntimeError(f"Expected 21 positive OCR rows, got {len(readings)}")
    expected_readings = {(entry["id"], roi) for entry in manifest["week"] if entry["ten_discard_banner"]
                         for roi in manifest["center_rois"]}
    if {(row["fixture"], row["roi"]) for row in readings} != expected_readings:
        raise RuntimeError("Ten banner OCR matrix is missing or duplicating a positive/ROI")
    for row in readings:
        if row["actualBanner"] != "true" or row["tenRemaining"] != "3":
            raise RuntimeError(f"Ten banner did not count exactly once: {row}")
    print("Verified 285 saved-image detector results and 21 positive OCR/count-once cases", flush=True)


def verify_discard_artifacts(output):
    with (output / "rendered-corners.csv").open(encoding="utf-8", newline="") as source:
        rows = list(csv.DictReader(source))
    if len(rows) != 24:
        raise RuntimeError(f"Expected 24 rendered cases, got {len(rows)}")
    for row in rows:
        if row["actualRank"] != row["expectedRank"] or row["actualSuit"] not in ("null", row["expectedSuit"]):
            raise RuntimeError(f"Wrong known rendered rank or suit: {row}")
    print("Verified all 24 rendered ranks and every known suit, including ordinary single-card cases", flush=True)


def connected_serial(requested):
    devices = adb("devices", capture_output=True, text=True).stdout.splitlines()[1:]
    authorized = [line.split()[0] for line in devices if line.split()[1:] == ["device"]]
    if requested:
        if requested not in authorized:
            raise RuntimeError(f"Device {requested} is not connected and authorized")
        return requested
    if len(authorized) != 1:
        raise RuntimeError("Connect exactly one authorized phone or pass --serial")
    return authorized[0]


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--reuse", action="store_true", help="keep the previous private input files")
    parser.add_argument("--extra", action="store_true", help="exercise cropped corners, rotations and timed replay")
    parser.add_argument("--serial", help="use this authorized adb device")
    parser.add_argument("--diagnostics", action="store_true", help="inspect failed corner/body reads only")
    parser.add_argument("--discard-all", action="store_true", help="verify discard button, physical hands and synthetic discard transitions")
    parser.add_argument("--ten-banner", action="store_true", help="verify central Ten discard banners and count-once transitions")
    parser.add_argument("--unavailable", action="store_true", help="verify saved no-available-cards frames and fast center plays")
    parser.add_argument("--unavailable-sweep", action="store_true", help="check Six and Nine at all 360 angles")
    parser.add_argument("--unavailable-landing", action="store_true", help="diagnose the gray flying Queen using saved pixels only")
    parser.add_argument("--rotation-sweep", action="store_true", help="test A,J,Q,K,10,5,4 at all 360 angles")
    parser.add_argument("--rotation-rank", choices=("A", "J", "Q", "K", "T", "5", "4"),
                        help="rerun one rotation rank; T means 10")
    parser.add_argument("--rotation-start", type=int, default=0, help="first rotation angle, default 0")
    parser.add_argument("--rotation-end", type=int, default=359, help="last rotation angle, default 359")
    options = parser.parse_args()
    unavailable_mode = options.unavailable or options.unavailable_sweep or options.unavailable_landing
    if sum((options.unavailable, options.unavailable_sweep, options.unavailable_landing)) > 1:
        parser.error("choose one unavailable-card replay mode")
    if unavailable_mode and (options.extra or options.diagnostics or options.rotation_sweep or
                             options.discard_all or options.ten_banner):
        parser.error("--unavailable is separate from other replay modes")
    if options.ten_banner and (options.extra or options.diagnostics or options.rotation_sweep or options.discard_all):
        parser.error("--ten-banner is separate from other replay modes")
    if options.discard_all and (options.extra or options.diagnostics or options.rotation_sweep):
        parser.error("--discard-all is separate from --extra, --diagnostics and --rotation-sweep")
    if options.rotation_sweep and (options.extra or options.diagnostics):
        parser.error("--rotation-sweep is separate from --extra and --diagnostics")
    if not options.rotation_sweep and (options.rotation_rank or options.rotation_start != 0 or options.rotation_end != 359):
        parser.error("rotation selectors require --rotation-sweep")
    if not 0 <= options.rotation_start <= options.rotation_end <= 359:
        parser.error("rotation angles must satisfy 0 <= start <= end <= 359")
    SERIAL = connected_serial(options.serial)
    print(f"Replay device {SERIAL}, local fixtures {len(FRAMES)}", flush=True)
    output = None
    inputs = [(path, path.name) for path in FRAMES]
    if options.rotation_sweep or options.discard_all or options.ten_banner or unavailable_mode:
        prefix = ("unavailable-landing" if options.unavailable_landing else
                  "unavailable-sweep" if options.unavailable_sweep else
                  "unavailable" if options.unavailable else "ten-banner" if options.ten_banner
                  else "discard" if options.discard_all else "rotation")
        output = ROOT / "app/build" / datetime.now().strftime(prefix + "-%Y%m%d-%H%M%S-%f")
        output.mkdir(parents=True)
        print(f"Replay output {output}", flush=True)
    if options.discard_all:
        inputs += discard_inputs(output)
    if options.ten_banner:
        inputs += ten_banner_inputs(output)
    if unavailable_mode:
        inputs += unavailable_inputs(output)
    subprocess.run([str(ROOT / "gradlew.bat"), "--offline", "-Preplay", ":app:assembleDebug"],
                   cwd=ROOT, check=True)
    adb("install", "-r", str(APK))
    if not FRAMES:
        raise RuntimeError("Missing local WePlay frames")
    for path, relative in inputs:
        stage_input(path, relative, options.reuse)
    print(f"Verified SHA-256 for all {len(inputs)} inputs", flush=True)
    command = adb_command("shell", "am", "instrument", "-w", "-r", "-e", "extra",
                          str(options.extra).lower(), "-e", "diagnostics", str(options.diagnostics).lower(),
                          "-e", "discardAll", str(options.discard_all).lower(),
                          "-e", "tenBanner", str(options.ten_banner).lower(),
                          "-e", "unavailable", str(options.unavailable).lower(),
                          "-e", "unavailableSweep", str(options.unavailable_sweep).lower(),
                          "-e", "unavailableLanding", str(options.unavailable_landing).lower(),
                          "-e", "rotationSweep", str(options.rotation_sweep).lower(),
                          "-e", "rotationStart", str(options.rotation_start),
                          "-e", "rotationEnd", str(options.rotation_end))
    if options.rotation_rank:
        command += ["-e", "rotationRank", options.rotation_rank]
    command.append(PACKAGE + "/com.jackaroo.screencatch.vision.Replay")
    lines = []
    with subprocess.Popen(command, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                          text=True, encoding="utf-8", errors="replace", bufsize=1) as process:
        for line in process.stdout:
            print(line, end="", flush=True)
            lines.append(line)
        process.wait()
    result = "".join(lines)
    if output:
        (output / "instrumentation.log").write_text(result, encoding="utf-8")
        artifacts = re.search(r"(?:ROTATION|DISCARD|TEN_BANNER|UNAVAILABLE(?:_SWEEP|_LANDING)?)_ARTIFACTS (files/(?:rotation|discard|ten-banner|unavailable(?:-sweep|-landing)?)-[0-9]+)", result)
        if artifacts:
            # Pull diagnostics before returning a failed instrumentation status.
            pull_rotation_artifacts(artifacts.group(1), output)
            if options.discard_all:
                verify_discard_artifacts(output)
            if options.ten_banner:
                verify_ten_banner_artifacts(output)
        else:
            raise RuntimeError(f"Replay run emitted no artifact directory; see {output}")
    if process.returncode != 0 or "INSTRUMENTATION_CODE: -1" not in result:
        sys.exit(1)
