"""用 adb 操作应用并截图。每一段单独处理错误，一段失败不影响后面。"""
import re, subprocess, sys, time, traceback
import xml.etree.ElementTree as ET

PACKAGE = "com.nlhaiuy.davnil"
OUT = sys.argv[1]
failures = []


def adb(*args, binary=False, check=False):
    result = subprocess.run(["adb", *args], capture_output=True, check=check, timeout=90)
    return result.stdout if binary else result.stdout.decode(errors="replace")


def shell(command):
    return adb("shell", command)


def nodes():
    for _ in range(4):
        shell("rm -f /sdcard/ui.xml; uiautomator dump /sdcard/ui.xml")
        text = adb("exec-out", "cat", "/sdcard/ui.xml")
        if "<hierarchy" in text:
            return list(ET.fromstring(text[text.index("<?xml"):]).iter("node"))
        time.sleep(1)
    raise RuntimeError("读不到界面结构")


def center(node):
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
    return (x1 + x2) // 2, (y1 + y2) // 2


def find(label, timeout=20, last=False):
    """按文字或无障碍描述查找；完全匹配优先。"""
    end = time.time() + timeout
    while True:
        all_nodes = nodes()
        for match in (lambda v: v == label, lambda v: label in v):
            hits = [n for n in all_nodes if match(n.get("text", "")) or match(n.get("content-desc", ""))]
            if hits:
                return center(hits[-1 if last else 0])
        if time.time() > end:
            raise RuntimeError(f"找不到「{label}」")
        time.sleep(1)


def tap(target, **kwargs):
    x, y = find(target, **kwargs) if isinstance(target, str) else target
    shell(f"input tap {x} {y}")
    time.sleep(1.5)


def hold(label):
    x, y = find(label)
    shell(f"input swipe {x} {y} {x} {y} 900")
    time.sleep(1.5)


def key(code, wait=1.5):
    shell(f"input keyevent {code}")
    time.sleep(wait)


def shot(name):
    with open(f"{OUT}/{name}.png", "wb") as f:
        f.write(adb("exec-out", "screencap", "-p", binary=True))
    print("截图", name, flush=True)


def restart():
    shell(f"am force-stop {PACKAGE}")
    shell(f"am start -W -n {PACKAGE}/.MainActivity")
    time.sleep(4)


def files_root():
    """回到文件页根目录。"""
    restart()
    tap("文件", last=True)
    tap("文件", last=True)


def section(name):
    def wrap(run):
        print("==", name, flush=True)
        try:
            run()
        except Exception as e:
            traceback.print_exc()
            failures.append(f"{name}: {e}")
            try:
                shot(f"fail-{name}")
            except Exception:
                pass
        return run
    return wrap


@section("login")
def _():
    restart()
    # 测试包版本号低，检查到更新时会弹窗挡住登录页；先等它出现并关掉
    try:
        tap("以后再说", timeout=40)
    except RuntimeError:
        pass
    find("登录")
    shot("01-login")
    tap("服务器地址")
    shell("input keycombination 113 29")
    shell("input text https://10.0.2.2:8443/dav/")
    tap("连接 ID")
    shell("input text demo")
    tap("应用密码")
    shell("input text demo")
    key("KEYCODE_ENTER", 5)
    find("照片")
    shot("02-root")


@section("folder")
def _():
    files_root()
    tap("一个名字比较长的项目资料文件夹")
    shot("03-long-folder")
    tap("子目录")
    shot("04-deep-empty")


@section("search-menu")
def _():
    files_root()
    tap("搜索")
    shell("input text IMG")
    time.sleep(1)
    shot("05-search")
    files_root()
    tap("视图和排序")
    shot("06-view-menu")


@section("rename")
def _():
    files_root()
    tap("更多操作", last=True)
    shot("07-entry-menu")
    tap("重命名")
    time.sleep(1)
    shot("08-rename")


@section("photos")
def _():
    files_root()
    tap("照片")
    shot("09-photo-list")
    tap("视图和排序")
    tap("网格视图")
    time.sleep(3)
    shot("10-grid")
    hold("IMG_20261201")
    shot("11-grid-selected")
    key("KEYCODE_BACK")
    tap("IMG_20261201")
    time.sleep(2)
    shot("12-viewer")
    tap("照片信息")
    shot("13-photo-info")
    key("KEYCODE_BACK")
    key("KEYCODE_BACK")
    tap("视图和排序")
    tap("列表视图")


@section("music")
def _():
    files_root()
    tap("音乐")
    tap("晴天的下午.mp3")
    time.sleep(3)
    shot("14-mini-player")
    x, y = find("下一首")
    tap((x // 3, y))
    time.sleep(2)
    shot("15-now-playing")
    tap("播放列表")
    shot("16-queue")
    key("KEYCODE_BACK")
    tap("播放或暂停")


@section("video")
def _():
    files_root()
    tap("视频")
    tap("旅行")
    tap("第 1 集.mp4")
    time.sleep(6)
    shot("17-video")
    # 播放中界面一直在动，读不了结构，直接点屏幕
    shell("input tap 300 300")
    time.sleep(1)
    shot("18-video-controls")
    key("KEYCODE_HOME", 3)
    shot("19-pip")


@section("tabs")
def _():
    files_root()
    tap("更多操作", last=True)
    tap("下载")
    time.sleep(2)
    shot("20-after-download")
    tap("传输", last=True)
    shot("21-transfers")
    tap("设置", last=True)
    shot("22-settings")
    shell("input swipe 500 1600 500 400 300")
    time.sleep(1)
    shot("23-settings-more")


@section("dark")
def _():
    shell("cmd uimode night yes")
    files_root()
    shot("24-dark-root")
    tap("设置", last=True)
    shot("25-dark-settings")
    shell("cmd uimode night no")


@section("app-lock")
def _():
    # 开应用锁，停在“移动”面板上离开 30 秒以上再回来，检查锁定页盖住面板
    shell("locksettings set-pin 1234")
    restart()
    tap("设置", last=True)
    for _ in range(4):
        if any(n.get("text") == "应用锁" for n in nodes()):
            break
        shell("input swipe 500 1600 500 700 300")
        time.sleep(1)
    tap("应用锁")
    tap("文件", last=True)
    tap("更多操作", last=True)
    tap("移动")
    shot("26-move-sheet")
    key("KEYCODE_HOME", 33)
    shell(f"am start -n {PACKAGE}/.MainActivity")
    time.sleep(4)
    shot("27-return-prompt")
    key("KEYCODE_BACK", 3)
    shot("28-locked")


@section("app-lock-cleanup")
def _():
    shell("locksettings clear --old 1234")


with open(f"{OUT}/result.txt", "w") as f:
    f.write("\n".join(failures) or "全部步骤完成")
