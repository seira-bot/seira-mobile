"""Print "<runtime id> <device type id>" for the newest iOS runtime that has the device.

Usage: pick-simulator.py <output of `xcrun simctl list runtimes -j`> <iphone|ipad|duo|pro>
"""

import json
import re
import sys

PATTERNS = {"iphone": r"iPhone \d+ Pro Max", "pro": r"iPhone \d+ Pro", "ipad": r"iPad Pro 13-inch.*", "duo": r"iPhone Duo.*"}


def version_key(runtime):
    return tuple(int(part) for part in runtime["version"].split("."))


def main(path, device):
    pattern = PATTERNS[device]
    runtimes = [
        runtime
        for runtime in json.load(open(path))["runtimes"]
        if runtime.get("isAvailable")
        and runtime.get("identifier", "").startswith("com.apple.CoreSimulator.SimRuntime.iOS")
    ]
    runtimes.sort(key=version_key, reverse=True)
    for runtime in runtimes:
        types = [t for t in runtime["supportedDeviceTypes"] if re.fullmatch(pattern, t["name"])]
        types.sort(key=lambda t: [int(n) for n in re.findall(r"\d+", t["name"])])
        if types:
            print(runtime["identifier"], types[-1]["identifier"])
            return 0
    for runtime in runtimes:
        names = sorted(t["name"] for t in runtime["supportedDeviceTypes"] if t["name"].startswith(("iPhone", "iPad")))
        print(runtime["identifier"], names, file=sys.stderr)
    print(f"No runtime has a device type that matches {pattern}", file=sys.stderr)
    return 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1], sys.argv[2]))
