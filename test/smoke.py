import os, re, subprocess, time
PKG = "com.yorgo.browser"
os.makedirs("shots", exist_ok=True)
log = open("shots/results.txt", "w")

def adb(*a, out=False):
    r = subprocess.run(["adb", *a], capture_output=True)
    return r.stdout if out else r.stdout.decode(errors="replace")

def say(msg):
    print(msg, flush=True); log.write(msg + "\n"); log.flush()

def shot(name):
    open(f"shots/{name}.png", "wb").write(adb("exec-out", "screencap", "-p", out=True))

def nodes():
    adb("shell", "uiautomator", "dump", "/sdcard/ui.xml")
    return re.findall(r"<node [^>]*>", adb("shell", "cat", "/sdcard/ui.xml"))

def tap(value, wait=3):
    for n in nodes():
        if f'text="{value}"' in n or f'content-desc="{value}"' in n:
            x1, y1, x2, y2 = map(int, re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', n).groups())
            adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
            time.sleep(wait); return True
    say(f"NOT FOUND: {value}"); return False

def check(step):
    alive = adb("shell", "pidof", PKG).strip()
    front = PKG in adb("shell", "dumpsys", "window", "displays")
    say(f"{step}: {'running' if alive and front else 'NOT RUNNING'}")

adb("logcat", "-c")
say(adb("install", "-r", "app/build/outputs/apk/debug/app-debug.apk").strip())
adb("shell", "am", "start", "-W", "-n", f"{PKG}/.MainActivity"); time.sleep(8)
if any("isn't responding" in n for n in nodes()): tap("Wait")
shot("1-home"); check("home")
tap("Wiki", 15); shot("2-wikipedia"); check("open shortcut")
tap("Home"); tap("YouTube", 25); shot("3-youtube"); check("youtube")
tap("Tabs"); shot("4-tabs"); tap("NEW TAB"); check("new tab")
tap("Search or type a site", 2); adb("shell", "input", "text", "example.com")
adb("shell", "input", "keyevent", "66"); time.sleep(12); shot("5-typed-address"); check("typed address")
adb("shell", "input", "keyevent", "4"); time.sleep(3); shot("6-back"); check("back")
tap("Search or type a site", 2); adb("shell", "input", "text", "speedtest.net")
adb("shell", "input", "keyevent", "66"); time.sleep(25); shot("8-ad-heavy-site"); check("ad-heavy site")
tap("Home"); shot("9-counter")
tap("Menu"); shot("7-menu"); tap("Clear my data"); check("clear data")
crash = adb("logcat", "-d", "-b", "crash").strip()
say("crashes: " + (crash[-3000:] if crash else "none"))
