"""用 adb 操作应用并截图。每一段单独处理错误，一段失败不影响后面。"""
import os, re, subprocess, sys, time, traceback
import xml.etree.ElementTree as ET

PACKAGE = "com.nlhaiuy.davnil"
OUT = sys.argv[1]
DATA = sys.argv[2]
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
    scrolls = 0
    while True:
        all_nodes = nodes()
        for match in (lambda v: v == label, lambda v: label in v):
            hits = [n for n in all_nodes if match(n.get("text", "")) or match(n.get("content-desc", ""))]
            if hits:
                return center(hits[-1 if last else 0])
        if time.time() > end:
            raise RuntimeError(f"找不到「{label}」")
        # 文件可能在屏幕下方，向上滑一段再找
        if re.search(r"\.(mp3|mp4|zip|txt|pdf|rar|7z|log)$", label) and scrolls < 3:
            shell("input swipe 500 1700 500 1100 300")
            scrolls += 1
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


def texts():
    return [n.get("text", "") for n in nodes()]


def row_menu(label):
    """点某一行右侧的“更多操作”。"""
    _, y = find(label)
    buttons = [center(n) for n in nodes() if n.get("content-desc") == "更多操作"]
    tap(min(buttons, key=lambda point: abs(point[1] - y)))


@section("archive")
def _():
    files_root()
    tap("照片打包.zip")
    time.sleep(2)
    shot("34-archive")
    tap("照片")
    shot("35-archive-folder")
    tap("IMG_20261201")
    time.sleep(2)
    shot("36-archive-image")
    key("KEYCODE_BACK")
    tap("全部保存")
    shot("37-archive-save-all")
    tap("保存")
    time.sleep(4)
    shot("38-archive-saved")
    shell("ls -R /sdcard/Download/davnil/照片打包 > /sdcard/saved.txt")
    listing = str(shell("cat /sdcard/saved.txt"))
    print("全部保存", listing.count(".jpg"), "张", flush=True)
    if listing.count(".jpg") != 6:
        raise RuntimeError("全部保存的文件数不对")


@section("pdf")
def _():
    files_root()
    tap("说明书.pdf")
    time.sleep(3)
    shot("39-pdf")
    shell("input swipe 500 1600 500 500 200")
    time.sleep(2)
    shot("40-pdf-page2")
    if "2 / 8" not in texts():
        raise RuntimeError("翻页后页码不对")
    key("KEYCODE_BACK")
    tap("说明书.pdf")
    time.sleep(3)
    if "2 / 8" not in texts():
        raise RuntimeError("没有回到上次看到的页")


@section("rar")
def _():
    files_root()
    tap("相册.rar")
    time.sleep(2)
    shot("41-rar")
    tap("照片")
    tap("IMG_20261201")
    time.sleep(2)
    shot("42-rar-image")
    if "1/2" not in texts():
        raise RuntimeError("RAR 里的图片没有打开")


def password(value):
    shell(f"input text {value}")
    time.sleep(1)
    tap("打开")
    time.sleep(3)


@section("encrypted-zip")
def _():
    files_root()
    tap("加密.zip")
    time.sleep(2)
    tap("IMG_20261201")
    shot("43-password")
    password("1234")
    shot("44-encrypted-image")
    if "1/1" not in texts():
        raise RuntimeError("加密 zip 里的图片没有打开")
    key("KEYCODE_BACK")
    tap("出行清单.txt")
    time.sleep(2)
    if not any("充电器" in t for t in texts()):
        raise RuntimeError("加密 zip 里中文名的文件没有打开")


@section("encrypted-7z")
def _():
    files_root()
    tap("加密目录.7z")
    time.sleep(3)
    password("1234")
    tap("出行清单.txt")
    time.sleep(2)
    shot("45-encrypted-7z-text")
    if not any("充电器" in t for t in texts()):
        raise RuntimeError("加密 7z 里的文本没有打开")


@section("archive-pdf")
def _():
    files_root()
    tap("照片打包.zip")
    time.sleep(2)
    tap("说明书.pdf")
    time.sleep(3)
    shot("46-archive-pdf")
    if "1 / 8" not in texts():
        raise RuntimeError("压缩包里的 PDF 没有在应用内打开")
    key("KEYCODE_BACK")
    if "照片" not in texts():
        raise RuntimeError("从 PDF 返回后不在压缩包里")


@section("large-text")
def _():
    files_root()
    tap("运行日志.log")
    time.sleep(3)
    shot("47-large-text")
    if not any(t.startswith("第 1 行") for t in texts()):
        raise RuntimeError("大文本没有在应用内打开")


@section("shuffle-play-next")
def _():
    files_root()
    tap("随机测试")
    tap("曲1.mp3")
    time.sleep(2)
    x, y = find("下一首")
    tap((x // 3, y))
    tap("随机播放")
    shot("29-shuffle-on")
    key("KEYCODE_BACK")
    results = []
    for n in (5, 2, 7, 4, 8, 3):
        row_menu(f"曲{n}.mp3")
        tap("下一首播放")
        tap("下一首", last=True)
        time.sleep(1.5)
        ok = f"曲{n}" in texts()
        results.append(f"曲{n}:{'对' if ok else '错'}")
    print("随机下一首", " ".join(results), flush=True)
    shot("30-shuffle-after")
    if any(r.endswith("错") for r in results):
        raise RuntimeError("随机播放时下一首不对 " + " ".join(results))


def tap_any(*labels, timeout=10):
    """系统界面的按钮大小写和语言不固定。"""
    end = time.time() + timeout
    while True:
        for node in nodes():
            value = (node.get("text") or node.get("content-desc") or "").lower()
            if value in [label.lower() for label in labels]:
                tap(center(node))
                return True
        if time.time() > end:
            return False
        time.sleep(1)


@section("upload-folder")
def _():
    local = os.path.join(OUT, "..", "upload-test")
    os.makedirs(os.path.join(local, "sub"), exist_ok=True)
    files = {"a.txt": "first", "b.txt": "second", "sub/c.txt": "third"}
    for name, content in files.items():
        with open(os.path.join(local, name), "w") as f:
            f.write(content)
    adb("push", local, "/sdcard/Download/", check=True)
    files_root()
    tap("新建或上传")
    tap("上传文件夹")
    time.sleep(3)
    shot("31-folder-picker")
    if not tap_any("upload-test", timeout=4):
        if not tap_any("Download", "Downloads"):
            tap_any("Show roots")
            tap_any("Download", "Downloads")
        if not tap_any("upload-test"):
            raise RuntimeError("系统选择器里找不到测试文件夹")
    if not tap_any("Use this folder"):
        raise RuntimeError("找不到“使用此文件夹”")
    tap_any("Allow")
    time.sleep(10)
    shot("32-after-upload")
    wrong = []
    for name, content in files.items():
        path = os.path.join(DATA, "upload-test", name)
        if not os.path.isfile(path) or open(path).read() != content:
            wrong.append(name)
    print("上传文件夹", "缺少或内容不对：" + ",".join(wrong) if wrong else "全部一致", flush=True)
    tap("传输", last=True)
    shot("33-upload-transfers")
    if wrong:
        raise RuntimeError("上传结果不对：" + ",".join(wrong))


def publish(version):
    """让测试服务器宣布有这个版本。"""
    with open(os.path.join(os.path.dirname(DATA), "update", "latest.json"), "w") as f:
        f.write('{"tag_name": "v%d", "assets": [{"browser_download_url": '
                '"https://10.0.2.2:8443/update/v%d.apk"}]}' % (version, version))


def wait_version(version, timeout=120):
    end = time.time() + timeout
    while time.time() < end:
        if f"versionCode={version} " in shell(f"dumpsys package {PACKAGE}"):
            return
        time.sleep(3)
    shot(f"fail-version-{version}")
    raise RuntimeError(f"没有装上版本 {version}")


def open_auto_update():
    restart()
    tap("设置", last=True)
    for _ in range(6):
        if any(n.get("text") == "自动更新" for n in nodes()):
            break
        shell("input swipe 500 1600 500 700 300")
        time.sleep(1)


@section("category")
def _():
    files_root()
    tap("分类", last=True)
    time.sleep(8)
    shot("54-categories")
    tap("图片")
    time.sleep(4)
    shot("55-category-images")
    tap("IMG_20261201_0930.jpg")
    time.sleep(3)
    shot("56-category-photo")
    key("KEYCODE_BACK")
    key("KEYCODE_BACK")
    tap("视频")
    time.sleep(4)
    shot("57-category-videos")
    key("KEYCODE_BACK")
    tap("音乐")
    shot("58-category-music")
    key("KEYCODE_BACK")
    tap("压缩包")
    shot("58-category-archives")
    key("KEYCODE_BACK")
    tap("文档")
    shot("59-category-documents")
    tap("打开所在文件夹")
    shot("59-category-jump")


@section("foreground-check")
def _():
    restart()
    time.sleep(6)
    publish(90001)
    key("KEYCODE_HOME", 3)
    shell(f"am start -n {PACKAGE}/.MainActivity")
    find("发现新版本 90001")
    shot("53-foreground-check")
    tap("以后再说")
    time.sleep(6)
    key("KEYCODE_HOME", 3)
    shell(f"am start -n {PACKAGE}/.MainActivity")
    time.sleep(5)
    if any("发现新版本" in t for t in texts()):
        raise RuntimeError("点过以后再说的版本不应该马上再弹")


@section("session-first-update")
def _():
    """没有 Shizuku：第一次要在系统里允许安装。"""
    publish(90001)
    open_auto_update()
    tap("检查更新")
    time.sleep(4)
    tap("更新", last=True)
    time.sleep(8)
    shot("60-system-prompt")
    toggled = False
    for step in range(8):
        if f"versionCode=90001 " in shell(f"dumpsys package {PACKAGE}"):
            break
        # 打开开关后确认框会直接弹出来，先看有没有
        if tap_any("Update", "Install", timeout=5):
            time.sleep(5)
        elif toggled:
            key("KEYCODE_BACK", 4)
        elif tap_any("Allow from this source", timeout=3):
            toggled = True
            time.sleep(3)
        else:
            tap_any("Settings", timeout=3)
        shot(f"62-step-{step}")
    wait_version(90001, 60)


@section("session-background-update")
def _():
    """允许过一次之后，离开应用就静默装好。"""
    publish(90002)
    restart()
    time.sleep(4)
    if any("发现新版本" in t for t in texts()):
        raise RuntimeError("能自动安装时不应该弹窗")
    key("KEYCODE_HOME", 20)
    shell(f"cmd jobscheduler run -f {PACKAGE} 3")
    wait_version(90002)
    time.sleep(5)
    shot("63-after-silent")


@section("shizuku-start")
def _():
    shell("am start -n moe.shizuku.privileged.api/moe.shizuku.manager.MainActivity")
    time.sleep(5)
    folder = shell("pm path moe.shizuku.privileged.api").split("package:")[1].split()[0].rsplit("/", 1)[0]
    print(shell(f"{folder}/lib/x86_64/libshizuku.so"), flush=True)
    time.sleep(5)
    shot("48-shizuku")


@section("shizuku-authorize")
def _():
    """在 Shizuku 应用里授权。"""
    shell("am force-stop moe.shizuku.privileged.api")
    shell("am start -n moe.shizuku.privileged.api/moe.shizuku.manager.MainActivity")
    time.sleep(5)
    shot("49-shizuku-home")
    # 标题带数量，如 “Authorized 0 applications”
    tap("uthorized", timeout=8)
    time.sleep(3)
    shot("49-shizuku-apps")
    tap("davnil")
    time.sleep(3)
    shot("50-shizuku-granted")


@section("shizuku-background-update")
def _():
    # 收回系统安装权限，这次只能靠 Shizuku
    shell(f"appops set {PACKAGE} REQUEST_INSTALL_PACKAGES deny")
    publish(90003)
    restart()
    key("KEYCODE_HOME", 20)
    shell(f"cmd jobscheduler run -f {PACKAGE} 3")
    wait_version(90003)
    time.sleep(5)
    if PACKAGE in shell("dumpsys activity activities | grep topResumedActivity"):
        raise RuntimeError("后台更新不应该把应用弹到前台")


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
