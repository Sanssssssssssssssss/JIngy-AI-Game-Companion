"""Read-only Android sampling during ordinary use. Only numeric status goes to disk."""
import argparse
import json
from pathlib import Path
import re
import subprocess
import time

PACKAGE = 'cn.xiaojing.duo'


def integer(data, key):
    match = re.search(rf'\b{re.escape(key)}:[ \t]*(-?\d+)\b', data)
    return int(match[1]) if match else None


def parse(battery, thermal, memory):
    # AOSP field definitions and units are linked in endurance.md.
    if 'UPDATES STOPPED' in battery or 'present: false' in battery:
        battery = ''
    sources = dict(re.findall(r'(\w+) powered: (true|false)', battery))
    powered = 'true' in sources.values()
    if not powered and not {'AC', 'USB', 'Wireless'} <= sources.keys():
        powered = None
    level, scale = integer(battery, 'level'), integer(battery, 'scale')
    temperature = integer(battery, 'temperature')
    if 'IsStatusOverride: false' not in thermal or 'HAL Ready: true' not in thermal:
        thermal = ''
    # Isolate the main process even if another process of the same package follows.
    block = next((chunk for chunk in memory.split('** MEMINFO in pid ')[1:]
                  if re.match(rf'^\d+ \[{re.escape(PACKAGE)}\] \*\*', chunk)), '')
    return dict(
        batteryPct=round(level*100/scale, 2) if scale and level is not None and 0 <= level <= scale else None,
        powered=powered,
        batteryC=temperature/10 if temperature is not None else None,
        thermalStatus=integer(thermal, 'Thermal Status'),
        pid=int(block.split()[0]) if block else None,
        pssKiB=integer(block, 'TOTAL PSS'), rssKiB=integer(block, 'TOTAL RSS'))


def sample(adb):
    def dump(*args):
        try:
            result = subprocess.run([*adb, 'shell', 'dumpsys', *args], timeout=8,
                                    capture_output=True, text=True, encoding='utf8', errors='replace')
        except subprocess.TimeoutExpired:
            return ''
        return result.stdout if result.returncode == 0 else ''
    return parse(dump('battery'), dump('thermalservice'), dump('meminfo', '-s', PACKAGE))


def summary(rows):
    def peak(key):
        return max((r[key] for r in rows if r[key] is not None), default=None)
    pids = [r['pid'] for r in rows if r['pid'] is not None]
    elapsed = rows[-1]['elapsedS']
    missing = {k: sum(r[k] is None for r in rows) for k in rows[0]}
    drain = None
    if elapsed and not missing['batteryPct'] and all(r['powered'] is False for r in rows):
        drain = round((rows[0]['batteryPct'] - rows[-1]['batteryPct'])*3600/elapsed, 2)
    return dict(samples=len(rows), elapsedS=elapsed,
                missing={k:v for k,v in missing.items() if v},
                pidChanges=sum(a != b for a,b in zip(pids, pids[1:])),
                peakPssKiB=peak('pssKiB'), peakRssKiB=peak('rssKiB'),
                peakBatteryC=peak('batteryC'), peakThermalStatus=peak('thermalStatus'),
                deviceBatteryPointsPerHour=drain)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--adb', default='adb')
    parser.add_argument('--serial', required=True)
    parser.add_argument('--out', type=Path, required=True)
    parser.add_argument('--minutes', type=int, default=180)
    parser.add_argument('--interval', type=int, default=60, help='seconds between polls (minimum 30)')
    args = parser.parse_args()
    duration = args.minutes*60
    if not 30 <= args.interval <= duration:
        parser.error('interval must be between 30 seconds and the duration of the run')
    adb = [args.adb, '-s', args.serial]
    rows = []
    args.out.parent.mkdir(parents=True, exist_ok=True)
    with args.out.open('x', encoding='utf8') as stream:
        start = time.monotonic()
        for elapsed in range(0, duration+1, args.interval):
            # Include the final sample without a pair of closely spaced dumps.
            if duration-elapsed < args.interval:
                elapsed = duration
            time.sleep(max(0, start+elapsed-time.monotonic()))
            row = dict(elapsedS=round(time.monotonic()-start, 2), **sample(adb))
            print(json.dumps(row), file=stream, flush=True)
            rows.append(row)
            if not elapsed and row['pid'] is None:
                parser.error('no app PID. Check the device, adb access and whether JIngy is running.')
    print(json.dumps(summary(rows)))


if __name__ == '__main__':
    main()
