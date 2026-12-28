#!/usr/bin/env python3
"""Exercise Fittee's main UI on a dedicated, freshly installed Android emulator."""

import argparse
from datetime import date, timedelta
import json
from pathlib import Path
import re
import subprocess
import time
import xml.etree.ElementTree as ET


class Device:
    def __init__(self, adb, serial, output):
        self.command = [adb, "-s", serial]
        self.output = output

    def call(self, *args):
        return subprocess.check_output([*self.command, *args], text=True).strip()

    def nodes(self):
        path = "/data/local/tmp/fittee-window.xml"
        for _ in range(3):
            try:
                if path not in self.call("shell", "uiautomator", "dump", path):
                    time.sleep(1)
                    continue
                xml = self.call("shell", "cat", path)
                return list(ET.fromstring(xml).iter("node"))
            except (subprocess.CalledProcessError, ET.ParseError):
                time.sleep(1)
        raise RuntimeError("Android did not produce an accessibility snapshot")

    @staticmethod
    def labels(node):
        return (node.get("text", ""), node.get("content-desc", ""))

    def find(self, label, contains=False):
        return [node for node in self.nodes() if any(
            (label in value if contains else label == value) for value in self.labels(node))]

    def see(self, label, contains=False):
        if not self.find(label, contains):
            raise AssertionError(f"Expected {label!r}")

    def tap(self, label, contains=False, index=0, search_scroll=False):
        attempts = 5 if search_scroll else 1
        for attempt in range(attempts):
            found = self.find(label, contains)
            if len(found) > index:
                self.tap_node(found[index])
                return
            if attempt + 1 < attempts:
                self.call("shell", "input", "swipe", "340", "1210", "340", "480", "430")
        raise AssertionError(f"Missing touch target {label!r}")

    def tap_node(self, node):
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
        self.call("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))

    def type(self, key, value):
        self.tap(key)
        self.call("shell", "input", "text", value)

    def overwrite(self, value, index=0):
        nodes = [node for node in self.nodes() if node.get("class") == "android.widget.EditText"]
        target = nodes[index]
        self.tap_node(target)
        self.call("shell", "input", "keyevent", "123")
        current = target.get("text", "")
        if current and not target.get("showing-hint-text") == "true":
            self.call("shell", "input", "keyevent", *(["67"] * min(64, len(current))))
        self.call("shell", "input", "text", value)

    def back(self):
        self.call("shell", "input", "keyevent", "4")

    def screenshot(self, name):
        time.sleep(0.35)
        with (self.output / f"{name}.png").open("wb") as file:
            subprocess.run([*self.command, "exec-out", "screencap", "-p"], stdout=file, check=True)

    def state(self):
        return json.loads(self.call("shell", "run-as", "com.fittee.app", "cat", "no_backup/fittee.json"))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("serial")
    parser.add_argument("output", type=Path)
    parser.add_argument("--adb", default="adb")
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=True)
    device = Device(args.adb, args.serial, args.output)
    device.call("shell", "am", "start", "-W", "-n", "com.fittee.app/.MainActivity")

    earlier = date.fromisoformat(device.call("shell", "date", "+%F")) - timedelta(days=2)
    if earlier.month != date.fromisoformat(device.call("shell", "date", "+%F")).month:
        device.tap("上个月")
    device.tap(str(earlier), contains=True)
    device.type("体重（kg，可留空）", "68.4")
    device.back()
    device.tap("保存体重")
    device.tap("胸")
    device.tap("二头")
    device.see("68.4 kg", contains=True)
    device.overwrite("68.8")
    device.back()
    device.tap("保存体重")
    state = device.state()
    assert state["days"] == [{"date": str(earlier), "weightKg": 68.8, "parts": ["CHEST", "BICEPS"]}]
    assert device.find("回到今天")[0].get("enabled") == "true"
    device.screenshot("calendar-with-data")
    device.tap("回到今天")
    assert device.find("回到今天")[0].get("enabled") == "false"
    print("Calendar: inline historical edit, independent parts, disabled return-to-today", flush=True)

    device.tap("健身")
    today = device.call("shell", "date", "+%F")
    device.see("训练日期 " + today)
    device.tap("哑铃平板卧推")
    device.tap("收藏 哑铃平板卧推")
    device.overwrite("2", 0)
    device.overwrite("55", 1)
    device.overwrite("6", 2)
    device.back()
    device.tap("保存记录")
    first = device.state()["sessions"]
    assert len(first) == 1 and first[0]["date"] == today
    assert first[0]["exercises"][0]["sets"] == [{"kg": 55, "reps": 6}] * 2
    assert "start" in first[0] and "end" in first[0]
    device.tap("收藏")
    device.see("哑铃平板卧推")
    device.tap("新一次训练")
    device.tap("哑铃平板卧推")
    device.see("55 kg × 6 次", contains=True)
    device.overwrite("60", 1)
    device.overwrite("5", 2)
    device.back()
    device.tap("保存记录")
    device.tap("分析")
    device.see("最重正式组（kg）")
    device.tap("哑铃平板卧推 ›")
    device.see("最重组 · 60 kg × 5 次", contains=True)
    device.screenshot("training-trend")
    print("Training: direct entry, repeated sets, separate same-day sessions, history and trend", flush=True)

    device.tap("食物")
    device.tap("收藏 米饭（熟）")
    device.tap("收藏")
    device.tap("米饭（熟）")
    device.see("约 195 kcal")
    device.overwrite("2", 0)
    device.see("约 390 kcal")
    device.overwrite("80.5", 1)
    device.see("约 104.65 kcal")
    assert not device.find("数据来源", contains=True)
    device.screenshot("food-portion")
    print("Food: favorite filter and portion conversion", flush=True)

    device.call("shell", "am", "force-stop", "com.fittee.app")
    device.call("shell", "am", "start", "-W", "-n", "com.fittee.app/.MainActivity")
    if earlier.month != date.fromisoformat(device.call("shell", "date", "+%F")).month:
        device.tap("上个月")
    device.tap(str(earlier), contains=True)
    device.see("68.8 kg", contains=True)
    state = device.state()
    assert len(state["sessions"]) == 2
    assert state["favorites"] == {"foods": ["米饭（熟）"], "exercises": ["BENCH"]}
    print("Persistence: records and both favorite lists survived a force-stop and cold start", flush=True)

    for label in ("检查更新", "导出备份", "从文件恢复", "本机快照", "Google Drive", "OneDrive"):
        if label == "检查更新":
            device.tap("设置", contains=True)
        if not device.find(label, contains=True):
            device.call("shell", "input", "swipe", "340", "1200", "341", "480", "450")
        device.see(label, contains=True)
    print("Settings: direct version, update and backup controls", flush=True)


if __name__ == "__main__":
    main()
