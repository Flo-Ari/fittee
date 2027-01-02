#!/usr/bin/env python3
"""Run the legacy Fittee UI regression suite on a dedicated Android emulator."""

import argparse
from datetime import date, timedelta
import json
from pathlib import Path
import re
import subprocess
import time
import xml.etree.ElementTree as ET


class Device:
    def __init__(self, adb, serial, output, activity):
        self.command = [adb, "-s", serial]
        self.output = output
        self.activity = f"com.fittee.app/{activity}"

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

    def see(self, label, contains=False, search_scroll=False):
        self.target(label, contains, 0, search_scroll)

    def tap(self, label, contains=False, index=0, search_scroll=False):
        self.tap_node(self.target(label, contains, index, search_scroll))

    def target(self, label, contains, index, search_scroll):
        attempts = 5 if search_scroll else 1
        for attempt in range(attempts):
            found = self.find(label, contains)
            if len(found) > index:
                return found[index]
            if attempt + 1 < attempts:
                self.call("shell", "input", "swipe", "340", "1210", "340", "480", "430")
        raise AssertionError(f"Missing element {label!r}")

    def tap_node(self, node):
        x1, y1, x2, y2 = self.bounds(node)
        self.call("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))

    @staticmethod
    def bounds(node):
        return tuple(map(int, re.findall(r"\d+", node.get("bounds"))))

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

    def scroll_top(self):
        self.call("shell", "input", "swipe", "340", "410", "340", "1300", "360")

    def clock(self, label, hour, minute):
        self.tap(label, contains=True)
        self.tap("Switch to text input", contains=True)
        self.overwrite(hour, 0)
        self.overwrite(minute, 1)
        self.tap("OK")

    def restart(self):
        self.call("shell", "am", "force-stop", "com.fittee.app")
        self.call("shell", "am", "start", "-W", "-n", self.activity)

    def see_selected(self, label):
        for _ in range(3):
            target = self.target(label, False, 0, True)
            if target.get("selected") == "true":
                return
            time.sleep(.5)
        raise AssertionError(f"{label!r} not selected")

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
    parser.add_argument("--activity", default=".LegacyActivity", choices=[".LegacyActivity", ".MainActivity"])
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=True)
    device = Device(args.adb, args.serial, args.output, args.activity)
    device.call("shell", "am", "start", "-W", "-n", device.activity)

    earlier = date.fromisoformat(device.call("shell", "date", "+%F")).replace(day=1) - timedelta(days=2)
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
    assert state["days"] == [{"date": str(earlier), "weightKg": 68.8, "parts": ["CHEST", "BICEPS"], "manualParts": True}]
    assert device.find("回到今天")[0].get("enabled") == "true"
    device.screenshot("calendar-with-data")
    device.see("数据不足", search_scroll=True)
    device.scroll_top()
    device.tap(str(earlier + timedelta(days=1)), contains=True)
    device.type("体重（kg，可留空）", "72.24")
    device.back()
    device.tap("保存体重")
    device.call("shell", "input", "swipe", "340", "1210", "340", "480", "430")
    device.see("上升 5%")
    device.scroll_top()
    device.overwrite("65.36")
    device.back()
    device.tap("保存体重")
    device.call("shell", "input", "swipe", "340", "1210", "340", "480", "430")
    device.see("下降 5%")
    device.screenshot("weight-trend")
    device.tap("回到今天")
    assert device.find("回到今天")[0].get("enabled") == "false"
    print("Calendar: inline historical edit, independent parts, disabled return-to-today", flush=True)

    device.tap("健身")
    today = device.call("shell", "date", "+%F")
    icon = device.find("训练计时")[0]
    analysis = device.find("分析")[0]
    assert device.bounds(icon)[0] > device.bounds(analysis)[0]
    assert device.bounds(icon)[1] == device.bounds(analysis)[1]
    device.tap("哑铃平板卧推")
    star = device.find("收藏 哑铃平板卧推")[0]
    cancel = device.find("取消")[0]
    save = device.find("保存记录")[0]
    assert device.bounds(star)[0] < device.bounds(cancel)[0] < device.bounds(save)[0]
    assert max(device.bounds(button)[1] for button in (star, cancel, save)) < min(
        device.bounds(button)[3] for button in (star, cancel, save))
    assert not device.find("组数")
    assert not device.find("添加不同正式组")
    device.see("第1组")
    device.see("添加正式组")
    device.screenshot("exercise-record-footer")
    assert not device.find("结束时间", contains=True)
    device.tap_node(star)
    device.overwrite("55", 0)
    device.overwrite("6", 1)
    device.tap("添加正式组")
    device.see("第2组")
    device.overwrite("55", 2)
    device.overwrite("6", 3)
    device.back()
    device.tap("保存记录")
    first = device.state()["sessions"]
    assert len(first) == 1 and first[0]["date"] == today
    assert first[0]["exercises"][0]["sets"] == [{"kg": 55, "reps": 6}] * 2
    assert "start" in first[0] and "end" in first[0]
    device.tap("训练计时")
    device.see("训练日期 " + today)
    device.clock("开始时间", "23", "40")
    device.clock("结束时间", "00", "15")
    device.see("结束时间 次日 00:15")
    device.screenshot("overnight-session")
    device.tap("保存")
    device.tap("背", index=0)
    device.tap("正手宽距高位下拉")
    device.overwrite("37", 0)
    device.overwrite("8", 1)
    device.back()
    device.tap("保存记录")
    together = device.state()["sessions"]
    assert len(together) == 1 and together[0]["id"] == first[0]["id"]
    assert (together[0]["start"], together[0]["end"]) == ("23:40", "00:15")
    assert [log["exercise"] for log in together[0]["exercises"]] == ["BENCH", "LAT_WIDE"]
    device.tap("日历")
    device.scroll_top()
    device.scroll_top()
    device.see(today + "，今天，训练部位 胸、背")
    device.tap("肩", search_scroll=True)
    device.see("训练部位 · 手动", contains=True)
    device.scroll_top()
    device.see(today + "，今天，训练部位 胸、肩、背")
    assert not device.find("清空部位")
    assert next(day for day in device.state()["days"] if day["date"] == today)["manualParts"]
    device.tap("恢复自动", search_scroll=True)
    assert not any(day["date"] == today for day in device.state()["days"])
    device.scroll_top()
    device.see(today + "，今天，训练部位 胸、背")
    print("Session timing: two exercises, cross-midnight, calendar auto/manual/reset", flush=True)

    device.tap("健身")
    device.tap("收藏")
    device.see("哑铃平板卧推")
    device.tap("训练计时")
    device.tap("新一次训练")
    device.tap("取消")
    device.tap("哑铃平板卧推")
    device.see("55 kg × 6 次", contains=True)
    device.see("第1组")
    device.tap("添加正式组")
    device.see("第2组")
    device.tap("添加正式组")
    device.see("第3组")
    device.tap("移除第2组")
    device.see("第2组")
    assert not device.find("第3组")
    device.tap("移除第2组")
    assert not device.find("第2组")
    device.overwrite("60", 0)
    device.overwrite("5", 1)
    device.back()
    device.tap("保存记录")
    device.tap("分析")
    device.see("最重正式组（kg）")
    device.tap("哑铃平板卧推 ›")
    device.see("最重组 · 60 kg × 5 次", contains=True)
    device.screenshot("training-trend")
    print("Training: direct entry, repeated sets, separate same-day sessions, history and trend", flush=True)

    device.tap("热量", index=0)
    device.see("拍照识别")
    assert not device.find("食物数据许可", contains=True)
    device.see("米饭（熟）")
    device.see("基础代谢估算")
    device.screenshot("mixed-energy-list")
    device.tap("基础代谢")
    device.tap("基础代谢估算")
    device.tap("男性")
    assert device.find("65.36")
    device.overwrite("18", 0)
    device.overwrite("175", 1)
    device.overwrite("70", 2)
    device.back()
    device.tap("计算")
    assert not device.find("约 1648.75 kcal/天")
    device.overwrite("30", 0)
    device.back()
    device.tap("计算")
    device.see("约 1648.75 kcal/天")
    device.screenshot("resting-kcal-per-day")
    device.tap("返回")
    device.tap("有氧")
    device.tap("椭圆机")
    device.overwrite("70", 0)
    device.overwrite("0", 1)
    device.back()
    device.tap("计算")
    assert not device.find("约 0 kcal")
    device.overwrite("30", 1)
    device.back()
    device.tap("计算")
    device.see("约 175 kcal")
    device.tap("高强度 · 9 MET")
    assert not device.find("约 175 kcal")
    device.tap("计算")
    device.see("约 315 kcal")
    device.screenshot("activity-kcal")
    device.tap("返回")
    device.tap("力量训练")
    device.tap("力量训练", index=1)
    device.overwrite("70", 0)
    device.overwrite("30", 1)
    device.back()
    device.tap("计算")
    device.see("约 122.5 kcal")
    device.tap("返回")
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
    print("Energy: mixed categories, REE, strength, cardio, bounds, favorites and portion conversion", flush=True)

    device.restart()
    device.tap("上个月")
    device.tap(str(earlier), contains=True)
    device.see("68.8 kg", contains=True)
    state = device.state()
    assert len(state["sessions"]) == 2
    assert state["favorites"] == {"foods": ["米饭（熟）"], "exercises": ["BENCH"]}
    print("Persistence: records and both favorite lists survived a force-stop and cold start", flush=True)

    device.tap("设置", contains=True)
    for label in ("检查更新", "导出", "导入", "本机快照", "Google Drive", "OneDrive"):
        if not device.find(label, contains=True):
            device.call("shell", "input", "swipe", "340", "1200", "341", "480", "450")
        device.see(label, contains=True)
    drive_buttons = [device.find(label) for label in ("上传", "下载", "打开云盘")]
    assert all(len(buttons) == 2 for buttons in drive_buttons)
    for row in range(2):
        bounds = [device.bounds(buttons[row]) for buttons in drive_buttons]
        assert len({box[1] for box in bounds}) == 1
        assert max(box[2] - box[0] for box in bounds) - min(box[2] - box[0] for box in bounds) <= 1
    device.tap("打开云盘", index=0)
    device.see("需要 Google Drive")
    device.tap("好")
    device.tap("星期日", search_scroll=True)
    assert not device.state()["preferences"]["mondayFirst"]
    assert device.find("星期日")[0].get("selected") == "true"
    device.tap("视觉服务", search_scroll=True)
    device.see("HTTPS 服务地址")
    device.tap("返回")
    device.tap("深色", search_scroll=True)
    device.see_selected("深色")
    device.screenshot("settings-dark")
    device.restart()
    device.screenshot("calendar-dark-after-restart")
    device.tap("设置", contains=True)
    device.tap("浅色", search_scroll=True)
    device.see_selected("浅色")
    device.screenshot("settings-light")
    device.tap("跟随系统", search_scroll=True)
    device.see_selected("跟随系统")
    device.call("shell", "cmd", "uimode", "night", "yes")
    device.see_selected("跟随系统")
    device.screenshot("settings-system-dark")
    device.call("shell", "cmd", "uimode", "night", "no")
    device.see_selected("跟随系统")
    device.screenshot("settings-system-light")
    print("Settings: direct version, update and backup controls", flush=True)


if __name__ == "__main__":
    main()
