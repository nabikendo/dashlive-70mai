"""Usa o app num Android emulado como uma pessoa usaria, com a A200 de mentira (a200.py).

Uso: roteiro.py <novo.apk> <antigo.apk> <video.h264> <pasta de saída>
Termina com erro se algum passo falhar. As fotos de cada tela ficam na pasta de saída.
"""
import os
import re
import subprocess
import sys
import threading
import time

P = "com.dashlive.app"
NEW, OLD, VIDEO, OUT = sys.argv[1:5]
HERE = os.path.dirname(os.path.abspath(__file__))
CAM = f"{OUT}/camera.txt"
os.makedirs(OUT, exist_ok=True)
failures = []


def run(*a, t=120):
    try:
        return subprocess.run(a, capture_output=True, timeout=t)
    except subprocess.TimeoutExpired:
        return subprocess.CompletedProcess(a, 1, b"", b"demorou demais")


def adb(*a, t=120):
    r = run("adb", *a, t=t)
    return (r.stdout + r.stderr).decode(errors="replace")


def sh(c, t=120):
    return adb("shell", c, t=t)


def check(ok, what, info=""):
    print(("ok      " if ok else "FALHOU  ") + what, str(info).strip()[:300], flush=True)
    if not ok:
        failures.append(what)
    return ok


def shot(name):
    png = run("adb", "exec-out", "screencap", "-p").stdout
    open(f"{OUT}/{name}.png", "wb").write(png)
    return png


def nodes():
    """O que está escrito na tela: (texto, descrição, id, limites)."""
    for _ in range(3):
        xml = sh("uiautomator dump /sdcard/u.xml > /dev/null 2>&1; cat /sdcard/u.xml; rm -f /sdcard/u.xml")
        found = []
        for m in re.findall(r"<node [^>]*>", xml):
            get = lambda k: (re.search(k + r'="([^"]*)"', m) or ["", ""])[1].replace("&quot;", '"').replace("&#10;", "\n")
            box = [int(x) for x in re.findall(r"\d+", get("bounds"))]
            if len(box) == 4:
                found.append((get("text"), get("content-desc"), get("resource-id").split("/")[-1], box))
        if found:
            return found
        time.sleep(1)
    return []


def find(what, seconds=8):
    """Procura pelo id, pelo texto inteiro ou por um pedaço dele."""
    end, q = time.time() + seconds, what.lower()
    while True:
        all_ = nodes()
        for match in (lambda n: q in (n[2].lower(), n[0].lower(), n[1].lower()), lambda n: q in n[0].lower() or q in n[1].lower()):
            for n in all_:
                if match(n):
                    return n
        if time.time() > end:
            return None
        time.sleep(0.5)


def tap(what, hold=False, seconds=8):
    n = find(what, seconds)
    if not n:
        return check(False, f"botão '{what}' na tela", [x[0] or x[1] for x in nodes() if x[0] or x[1]][:25])
    x, y = (n[3][0] + n[3][2]) // 2, (n[3][1] + n[3][3]) // 2
    sh(f"input swipe {x} {y} {x} {y} 1500" if hold else f"input tap {x} {y}")
    time.sleep(1.5)
    return True


def open_app():
    return sh(f"am start -W -n {P}/.MainActivity")


def alive(step):
    crash = [x for x in adb("logcat", "-b", "crash", "-d").splitlines() if x and not x.startswith("---")]
    pid = sh(f"pidof {P}").strip()
    adb("logcat", "-b", "crash", "-c")
    useful = [x for x in crash if re.search(r"FATAL|Fatal signal|Exception|Error|Caused by|\tat |Abort|Process:|  #\d\d ", x)]
    if crash:
        print("\n".join((useful or crash)[:45]), flush=True)
    return check(bool(pid) and not crash, f"{step}: o app segue aberto, sem erro", f"pid {pid}")


def finish():
    for name, text in (("saidas", sh(f"dumpsys activity exit-info {P}")), ("memoria", sh(f"dumpsys meminfo {P}")), ("logcat", adb("logcat", "-d"))):
        open(f"{OUT}/{name}.txt", "w").write(text)
    camera_off()
    print(f"\n{len(failures)} falhas", *failures, sep="\n- " if failures else "")
    sys.exit(1 if failures else 0)


def moving():
    a = run("adb", "exec-out", "screencap", "-p").stdout
    time.sleep(1)
    return a != run("adb", "exec-out", "screencap", "-p").stdout


def gallery(kind):
    return sh(f"content query --uri content://media/external/{kind}/media --projection _display_name:_size:relative_path")


camera = None


def camera_on():
    global camera
    camera = subprocess.Popen(["sudo", sys.executable, f"{HERE}/a200.py", VIDEO, CAM])
    time.sleep(1)


def camera_off():
    run("sudo", "pkill", "-f", "a200.py")
    camera.wait()


def heard(what):
    return os.path.exists(CAM) and what in open(CAM).read()


def drive():
    """Anda a ~50 km/h pela Av. Nove de Julho, em São Paulo (lugar público, só para haver rua no mapa)."""
    lat, lon = -23.5614, -46.6559
    while True:
        adb("emu", "geo", "fix", f"{lon:.6f}", f"{lat:.6f}", "760", "10", "27")
        lat, lon = lat + 0.0000717, lon - 0.0001115
        time.sleep(1)


# ------------------------------------------------------------------ preparo
for c in ("settings put secure immersive_mode_confirmations confirmed", "settings put system screen_off_timeout 1800000",
          "settings put global window_animation_scale 0", "settings put global transition_animation_scale 0", "svc power stayon true",
          "input keyevent KEYCODE_WAKEUP", "wm dismiss-keyguard"):
    sh(c)
print("Android", sh("getprop ro.build.version.release").strip(), sh("getprop ro.product.cpu.abilist").strip(), sh("wm size").strip(), sh("wm density").strip())
camera_on()
threading.Thread(target=drive, daemon=True).start()
adb("logcat", "-b", "all", "-c")

# ------------------------------------------------------------------ atualização por cima da versão anterior
check("Success" in (r := adb("install", "-g", OLD, t=300)), "instala a versão anterior", r)
open_app()
time.sleep(12)
shot("01_versao_anterior")
tap("Pular")
alive("versão anterior")
sh("input keyevent KEYCODE_HOME")
check("Success" in (r := adb("install", "-r", "-g", NEW, t=300)), "atualiza por cima dela", r)
print(sh(f"dumpsys package {P} | grep -m1 versionName").strip())

# ------------------------------------------------------------------ abrir
r = open_app()
time.sleep(8)
shot("02_abre")
if not alive("abre"):
    finish()  # o resto do roteiro não faz sentido
print("tempo para abrir:", (re.search(r"TotalTime: (\d+)", r) or ["", "?"])[1], "ms")
if check(bool(find("Novidades do DashLive")), "mostra as novidades, e não a introdução: os ajustes ficaram"):
    tap("Fechar")
check(bool(find("AO VIVO", 40)) and heard("RTSP PLAY"), "acha a câmera pelo Wi-Fi e fica ao vivo")
time.sleep(12)
shot("03_estrada")
check(moving(), "a Estrada se mexe")
alive("Estrada")

# ------------------------------------------------------------------ vídeo, foto e últimos 30 s
tap("btnRoad")
time.sleep(3)
shot("04_video")
check(moving(), "o vídeo anda")
tap("btnPhoto")
time.sleep(3)
check("DashLive_" in (r := gallery("images")), "a foto está na galeria", r)
tap("btnClip")
time.sleep(6)
r = gallery("video")
name = re.search(r"_display_name=(DashLive_[^,]+\.mp4)", r)
if check(bool(name), "o vídeo dos últimos segundos está na galeria", r):
    adb("pull", f"/sdcard/DCIM/DashLive/{name[1]}", f"{OUT}/salvo.mp4")
    info = run("ffprobe", "-v", "error", "-show_entries", "stream=codec_name,width,height:format=duration", "-of", "csv=p=0", f"{OUT}/salvo.mp4")
    errors = run("ffmpeg", "-v", "error", "-i", f"{OUT}/salvo.mp4", "-f", "null", "-").stderr.decode()
    check(b"h264,640,360" in info.stdout and not errors, "o vídeo salvo toca inteiro", info.stdout.decode().replace("\n", " ") + errors)
alive("foto e vídeo")

# ------------------------------------------------------------------ lentes
tap("btnChannel")
shot("05_cameras")
tap("Câmera traseira")
time.sleep(3)
check(heard("sensor=1"), "troca para a câmera traseira")
tap("btnChannel")
tap("Câmera frontal")
time.sleep(3)
alive("troca de câmera")

# ------------------------------------------------------------------ Estrada andando, com a rua do mapa, e tela cheia
tap("btnRoad")
time.sleep(6)
shot("06_estrada_andando")
tap("btnFullscreen")
time.sleep(3)
shot("07_tela_cheia")
tap("btnExitFs")
alive("tela cheia")

# ------------------------------------------------------------------ ajustes: liga o aviso de colisão
tap("btnSettings")
shot("08_ajustes")
tap("Aviso de colisão frontal")
size = [int(x) for x in re.findall(r"\d+", sh("wm size").splitlines()[-1])]
w, h = max(size), min(size)
for i in range(4):
    sh(f"input swipe {w // 2} {h * 3 // 4} {w // 2} {h // 4} 300")
    time.sleep(1)
    shot(f"09_ajustes_{i}")
tap("Salvar")
alive("ajustes")
for i in range(3):
    time.sleep(3)
    shot(f"10_aviso_{i}")

# ------------------------------------------------------------------ viagens e mapas offline
tap("btnRoad", hold=True)
shot("11_viagens")
if trip := next((n for n in nodes() if re.search(r"\d+ km|\d{2}/\d{2}", n[0])), None):
    sh(f"input tap {(trip[3][0] + trip[3][2]) // 2} {(trip[3][1] + trip[3][3]) // 2}")
    time.sleep(2)
    shot("12_viagem")
    if tap("Compartilhar (GPX)"):
        time.sleep(3)
        shot("13_compartilhar")
        top = sh("dumpsys activity activities | grep -m1 -E 'topResumedActivity|mResumedActivity'")
        check("esolver" in top or "hooser" in top, "abre o compartilhar do Android", top)
        sh("input keyevent KEYCODE_BACK")
else:
    check(False, "a viagem está na lista", [n[0] for n in nodes()][:20])
alive("viagens")
open_app()
if find("Fechar", 1):
    tap("Fechar")
tap("btnSettings")
tap("Mapas offline")
shot("14_mapas_offline")
sh("input keyevent KEYCODE_BACK")
alive("mapas offline")

# ------------------------------------------------------------------ janela flutuante
open_app()
if find("btnFloat", 2):
    tap("btnFloat")
else:
    tap("btnChannel")
    tap("Janela flutuante")
time.sleep(4)
shot("15_janela")
check("pinned" in sh("dumpsys activity activities | grep -i -m1 'mode=pinned'"), "abre a janela flutuante")
check(moving(), "o vídeo anda na janela")
alive("janela flutuante")
open_app()
time.sleep(4)
shot("16_volta_da_janela")

# ------------------------------------------------------------------ câmera desligada e religada, sair e voltar
camera_off()
time.sleep(12)
shot("17_camera_desligada")
camera_on()
check(bool(find("AO VIVO", 60)), "a imagem volta sozinha quando a câmera religa")
sh("input keyevent KEYCODE_HOME")
time.sleep(8)
open_app()
check(bool(find("AO VIVO", 40)), "a imagem volta ao reabrir o app")
alive("sair e voltar")

# ------------------------------------------------------------------ toques ao acaso
r = sh(f"monkey -p {P} --throttle 70 --pct-syskeys 0 --pct-appswitch 2 --ignore-security-exceptions -s 7 1500", t=400)
check("Monkey finished" in r and "CRASH" not in r and "NOT RESPONDING" not in r, "aguenta 1.500 toques ao acaso", r[-300:])
open_app()
time.sleep(5)
shot("18_depois_dos_toques")
alive("toques ao acaso")

finish()
