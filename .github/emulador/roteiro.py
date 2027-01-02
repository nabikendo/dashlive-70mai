"""Usa o app num Android emulado como uma pessoa usaria, com a A200 de mentira (a200.py).

Uso: roteiro.py <parte> <novo.apk> <antigo.apk> <video.h264> <pasta de saída>
Partes: estrada (atualização por cima da versão anterior e cena 3D), video, ajustes, toques, janela (a flutuante por
cima de outros apps) e defeito (a janela que abria fora da tela). Nas duas últimas o "antigo" é a 1.15.0-rc.1, e elas
mostram o antes e o depois da correção.
Termina com erro se algum passo falhar. As fotos de cada tela ficam na pasta de saída.
"""
import os
import re
import subprocess
import sys
import threading
import time

P = "com.dashlive.app"
PART, NEW, OLD, VIDEO, OUT = sys.argv[1:6]
HERE = os.path.dirname(os.path.abspath(__file__))
CAM = f"{OUT}/camera.txt"
os.makedirs(OUT, exist_ok=True)
failures = []
slow = 0  # comandos seguidos sem resposta
anrs = 0  # quantas vezes o Android disse que o app não responde


def run(*a, t=45):
    global slow
    try:
        r = subprocess.run(a, capture_output=True, timeout=t)
        slow = 0
    except subprocess.TimeoutExpired:
        slow += 1
        r = subprocess.CompletedProcess(a, 1, b"", b"demorou demais")
    if a[0] == "adb" and (slow > 2 or re.search(rb"no devices|device offline|device '[^']*' not found", r.stderr)):
        lost()
    return r


def lost():
    print("O EMULADOR parou de responder; o resto desta parte não foi testado.", *failures, sep="\n- ", flush=True)
    subprocess.run("sudo dmesg | tail -6; pgrep -fa qemu-system | cut -c1-80", shell=True)
    os._exit(1)


def adb(*a, t=45):
    r = run("adb", *a, t=t)
    return (r.stdout + r.stderr).decode(errors="replace")


def sh(c, t=45):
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


def scroll_to(what):
    """Rola a tela aberta até achar."""
    for _ in range(25):
        if find(what, 0):
            return tap(what)
        sh(f"input swipe {W // 2} {H * 2 // 3} {W // 2} {H // 3} 400")
        time.sleep(0.5)
    return check(False, f"'{what}' na tela, rolando")


def open_app():
    return sh(f"am start -W -n {P}/.MainActivity")


def crashes():
    """Erros que fecharam o app desde a última vez, com as linhas que dizem onde foi."""
    log = [x for x in adb("logcat", "-b", "crash", "-d").splitlines() if x and not x.startswith("---")]
    adb("logcat", "-b", "crash", "-c")
    lines = [re.sub(r"^.{18}\s*\d+\s+\d+ ", "", x) for x in log]
    say = [x[:230] for x in lines if re.search(r"FATAL|signal \d|Exception|Error|Caused by|\tat |Abort|reason|  #0\d |dashlive\.app\.\w+\.", x)]
    print(*say[:30], sep="\n", flush=True) if log else None
    return log


def stuck():
    """O Android avisou que o app não responde? Toca em "Esperar" e devolve o motivo."""
    global anrs
    found = re.findall(r"am_anr\s*: (\[.*" + re.escape(P) + r".*)", adb("logcat", "-b", "events", "-d"))
    new, anrs = found[anrs:], len(found)
    if new and find("Wait", 2):
        tap("Wait")
    return new


def alive(step):
    bad, slow_, pid = crashes(), stuck(), sh(f"pidof {P}").strip()
    return check(bool(pid) and not bad and not slow_, f"{step}: o app segue aberto, sem erro", f"pid {pid} {slow_ or ''}")


def settle():
    """Espera o Android se arrumar: na primeira vez que liga, ele usa a máquina toda e recria as telas abertas."""
    def cpu():
        v = [int(x) for x in sh("head -1 /proc/stat").split()[1:9]]
        return v[3] + v[4], sum(v)
    calm, start, a = 0, time.time(), cpu()
    while calm < 3 and time.time() < start + 180:
        time.sleep(4)
        b = cpu()
        calm = calm + 1 if (b[0] - a[0]) / max(b[1] - a[1], 1) > 0.6 else 0
        a = b
    print(f"Android assentado em {time.time() - start:.0f} s" if calm == 3 else "o Android ainda está ocupado", flush=True)


def relaunches():
    return re.findall(r"wm_relaunch\w*: .*" + re.escape(P) + r".*", adb("logcat", "-b", "events", "-d"))


def recreate():
    """O Android recria a tela quando o tamanho da letra muda (e de novo quando volta). Devolve os erros."""
    before = len(relaunches())
    for size in ("1.15", "1.0"):
        sh(f"settings put system font_scale {size}")
        time.sleep(8)
    print("telas recriadas:", len(relaunches()) - before, relaunches()[-1:], flush=True)
    return crashes()


def finish():
    for name, c in (("saidas", f"dumpsys activity exit-info {P}"), ("memoria", f"dumpsys meminfo {P}"), ("midia", "dumpsys media.metrics | grep -i 'codec.*dashlive' | tail -3")):
        open(f"{OUT}/{name}.txt", "w").write(sh(c))
    camera_off()
    print(f"\n{len(failures)} falhas", *failures, sep="\n- " if failures else "", flush=True)
    os._exit(1 if failures else 0)


def moving(seconds=1):
    a = run("adb", "exec-out", "screencap", "-p").stdout
    time.sleep(seconds)
    b = run("adb", "exec-out", "screencap", "-p").stdout
    return bool(a) and bool(b) and a != b


def gallery(kind):
    return sh(f"content query --uri content://media/external/{kind}/media --projection _display_name:_size:relative_path")


camera = None


def camera_on():
    global camera
    camera = subprocess.Popen(["sudo", sys.executable, f"{HERE}/a200.py", VIDEO, CAM])
    time.sleep(1)


def camera_off():
    subprocess.run(["sudo", "pkill", "-f", "a200.py"])
    camera.wait()


def heard(what):
    return os.path.exists(CAM) and what in open(CAM).read()


def live(seconds=40):
    return bool(find("AO VIVO", seconds))


def drive():
    """Anda a ~50 km/h pela Av. Nove de Julho, em São Paulo (lugar público, só para haver rua no mapa)."""
    lat, lon = -23.5614, -46.6559
    while True:
        subprocess.run(["adb", "emu", "geo", "fix", f"{lon:.6f}", f"{lat:.6f}", "760", "10", "27"], capture_output=True)
        lat, lon = lat + 0.0000717, lon - 0.0001115
        time.sleep(1)


def install_new():
    check("Success" in (r := adb("install", "-g", NEW, t=300)), "instala", r)
    r = open_app()
    time.sleep(6)
    shot("01_primeira_vez")
    tap("Pular")
    if not alive("abre"):
        finish()


def road_style():
    """Toca no botão desenhado na Estrada: cena 3D ↔ sobre o vídeo."""
    sh(f"input tap {int(W - 95 * DP)} {int(H - (148 if TABLET else 128) * DP)}")
    time.sleep(2)


# ------------------------------------------------------------------ as partes
def part_estrada():
    """A atualização por cima da versão anterior e a cena 3D (que sem placa de vídeo é muito lenta)."""
    check("Success" in (r := adb("install", "-g", OLD, t=300)), "instala a versão anterior", r)
    open_app()
    time.sleep(12)
    shot("01_versao_anterior")
    bad = crashes() + recreate()
    print("versão anterior, com a tela recriada:", "FECHOU com erro" if bad else "aguentou", flush=True)
    open_app()
    if find("Pular", 10):
        tap("Pular")
    time.sleep(3)
    sh("input keyevent KEYCODE_HOME")
    crashes()

    check("Success" in (r := adb("install", "-r", "-g", NEW, t=300)), "atualiza por cima dela", r)
    print(sh(f"dumpsys package {P} | grep -m1 versionName").strip())
    r = open_app()
    time.sleep(6)
    shot("02_abre")
    if not alive("abre"):
        finish()
    print("tempo para abrir:", (re.search(r"TotalTime: (\d+)", r) or ["", "?"])[1], "ms")
    if check(bool(find("Novidades do DashLive")), "mostra as novidades, e não a introdução: os ajustes ficaram"):
        tap("Fechar")
    check(live() and heard("RTSP PLAY"), "acha a câmera pelo Wi-Fi e fica ao vivo")
    for i in range(4):
        shot(f"03_estrada_{i}")
        time.sleep(7)
    check(moving(4), "a Estrada se mexe")
    alive("Estrada 3D")
    check(not recreate(), "o Android recria a tela com a Estrada 3D aberta, sem erro")
    check(live(), "a imagem volta depois disso")
    time.sleep(8)
    shot("04_recriada")
    sh("input keyevent KEYCODE_BACK")
    time.sleep(6)
    check(not crashes(), "fecha com o botão Voltar, sem erro")
    open_app()
    check(live(), "abre de novo")
    time.sleep(8)
    shot("05_abre_de_novo")
    alive("abre de novo")


def part_video():
    install_new()
    tap("btnRoad")
    check(live(), "acha a câmera pelo Wi-Fi e fica ao vivo")
    time.sleep(12)
    shot("02_video")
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

    tap("btnChannel")
    shot("03_cameras")
    tap("Câmera traseira")
    time.sleep(3)
    check(heard("sensor=1"), "troca para a câmera traseira")
    tap("btnChannel")
    tap("Câmera frontal")
    time.sleep(3)
    alive("troca de câmera")

    tap("btnFullscreen")
    time.sleep(3)
    shot("04_tela_cheia")
    tap("btnExitFs")
    alive("tela cheia")

    if find("btnFloat", 2):
        tap("btnFloat")
    else:
        tap("btnChannel")
        tap("Janela flutuante")
    time.sleep(4)
    shot("05_janela")
    check("pinned" in sh("dumpsys activity activities | grep -i -m1 'mode=pinned'"), "abre a janela flutuante")
    check(moving(), "o vídeo anda na janela")
    alive("janela flutuante")
    open_app()
    time.sleep(4)
    shot("06_volta_da_janela")

    camera_off()
    time.sleep(12)
    shot("07_camera_desligada")
    camera_on()
    check(live(60), "a imagem volta sozinha quando a câmera religa")
    sh("input keyevent KEYCODE_HOME")
    time.sleep(8)
    open_app()
    check(live(), "a imagem volta ao reabrir o app")
    alive("sair e voltar")


def part_ajustes():
    install_new()
    road_style()
    check(live(), "acha a câmera pelo Wi-Fi e fica ao vivo")
    time.sleep(15)
    shot("02_sobre_o_video")
    alive("Estrada sobre o vídeo")

    tap("btnSettings")
    shot("03_ajustes")
    tap("Aviso de colisão frontal")
    for i in range(4):
        sh(f"input swipe {W // 2} {H * 3 // 4} {W // 2} {H // 4} 300")
        time.sleep(1)
        shot(f"04_ajustes_{i}")
    tap("Salvar")
    alive("ajustes")
    for i in range(4):
        time.sleep(3)
        shot(f"05_aviso_{i}")

    tap("btnRoad", hold=True)
    shot("06_viagens")
    if trip := next((n for n in nodes() if re.search(r"\d{2}/\d{2}/\d{4}", n[0])), None):
        sh(f"input tap {(trip[3][0] + trip[3][2]) // 2} {(trip[3][1] + trip[3][3]) // 2}")
        time.sleep(2)
        shot("07_viagem")
        if tap("Compartilhar (GPX)"):
            time.sleep(3)
            shot("08_compartilhar")
            top = sh("dumpsys activity activities | grep -m1 -E 'topResumedActivity|mResumedActivity'")
            check("esolver" in top or "hooser" in top, "abre o compartilhar do Android", top)
            sh("input keyevent KEYCODE_BACK")
            time.sleep(2)
            saved = lambda: set(re.findall(r"viagem_\w+\.csv", sh(f"ls /sdcard/Android/data/{P}/files/viagens")))
            before = saved()
            tap("btnRoad", hold=True)
            tap("Apagar todas")
            tap("Apagar")
            check(bool(before) and not before & saved(), "apaga a viagem", before)
            shot("08_apagada")
    else:
        check(False, "a viagem está na lista", [n[0] for n in nodes()][:20])
    alive("viagens")
    open_app()
    if find("Fechar", 1):
        tap("Fechar")
    tap("btnSettings")
    scroll_to("Mapas offline")
    time.sleep(1)
    shot("09_mapas_offline")
    check(bool(find("Mapas offline", 3)) and not find("Salvar", 0), "abre os mapas offline", [n[0] for n in nodes() if n[0]][:8])
    sh("input keyevent KEYCODE_BACK")
    alive("mapas offline")


def part_toques():
    install_new()
    road_style()
    live()
    # os outros apps do Android emulado às vezes param de responder: só o nosso conta
    r = sh(f"monkey -p {P} --throttle 70 --pct-syskeys 0 --pct-appswitch 2 --ignore-security-exceptions --ignore-timeouts --ignore-crashes -s 7 1500 2>/dev/null", t=500)
    check("Events injected: 1500" in r and f"CRASH: {P}" not in r and f"NOT RESPONDING: {P}" not in r, "aguenta 1.500 toques ao acaso", r[-300:])
    open_app()
    time.sleep(5)
    shot("02_depois_dos_toques")
    alive("toques ao acaso")


def pinned():
    """Quanto da janela flutuante aparece na tela de agora (None = não há janela), onde ela está e o tamanho da tela."""
    m = size = None
    for _ in range(4):
        for c in ("am stack list", "dumpsys activity activities"):
            m = m or re.search(r"mBounds=Rect\((-?\d+), (-?\d+) - (-?\d+), (-?\d+)\)[^}]*?mWindowingMode=pinned", sh(c))
        if size := re.search(r"cur=(\d+)x(\d+)", sh("dumpsys window displays")):
            break
        time.sleep(1)
    w, h = (int(x) for x in size.groups()) if size else (0, 0)
    if not m:
        return None, None, (w, h)
    l, t, r, b = (int(x) for x in m.groups())
    seen = max(0, min(r, w) - max(l, 0)) * max(0, min(b, h) - max(t, 0))
    return seen / max((r - l) * (b - t), 1), (l, t, r, b), (w, h)


def where(name, step, must):
    share, box, screen = pinned()
    shot(name)
    info = f"{share:.0%} de {box} na tela {screen}" if box else f"não há janela; tela {screen}"
    if must:
        return check(box and share > 0.95, f"{step}: a janela aparece", info)
    print(f"{'aparece' if box and share > 0.5 else 'NÃO APARECE'} {step}:", info, flush=True)


def turn(side):
    """Gira o aparelho, com o giro automático desligado. None = volta ao automático (o emulador está em pé)."""
    sh(f"settings put system accelerometer_rotation {int(side is None)}; settings put system user_rotation {side or 0}")
    time.sleep(6)


def part_janela():
    """O app deitado, a tela inicial em pé e, depois, outro app que gira: a janela precisa ficar à vista."""
    for apk, when, must in ((OLD, "antes da correção", False), (NEW, "com a correção", True)):
        sh(f"pm uninstall {P}")
        if must:
            install_new()
        else:
            print(adb("install", "-g", apk, t=300).strip(), flush=True)
            open_app()
            time.sleep(6)
            tap("Pular")
        tap("btnRoad")  # sem placa de vídeo, a cena 3D leva segundos por quadro e trava o emulador
        live()
        for scale in ("1", "0"):
            for x in ("window_animation_scale", "transition_animation_scale", "animator_duration_scale"):
                sh(f"settings put global {x} {scale}")
            name, step = f"{'2' if must else '1'}_anim{scale}", f"{when}, {'com' if scale == '1' else 'sem'} animações"
            turn(None)
            open_app()
            time.sleep(4)
            if find("btnFloat", 1):
                tap("btnFloat")
            else:
                tap("btnChannel")
                tap("Janela flutuante")
            time.sleep(6)
            where(f"{name}_inicio", f"{step}, tela inicial", must)
            sh("am start -a android.intent.action.VIEW_DOWNLOADS")
            time.sleep(4)  # girar no instante em que outro app abre trava a janela no Android 17 (erro dele)
            turn(1)
            where(f"{name}_deitado", f"{step}, outro app deitado", must)
            turn(0)
            where(f"{name}_em_pe", f"{step}, outro app em pé", must)
            open_app()
            time.sleep(5)
            shot(f"{name}_volta")
            if must:
                check(pinned()[0] is None and live(5), f"{step}: volta à tela inteira")
                alive(step)
            sh("input keyevent KEYCODE_HOME")
            time.sleep(3)
        print(*re.findall(r"janela fora da tela.*", adb("logcat", "-d", "-s", "DashLive")), sep="\n", flush=True)
        adb("logcat", "-b", "main", "-c")
    alone()


def float_():
    """Abre a janela flutuante. Com a tela sempre mudando, às vezes o Android não diz o que está escrito nela."""
    for _ in range(3):
        if not pinned()[1] and find("btnChannel", 6) and tap("btnChannel") and find("Janela flutuante", 6):
            tap("Janela flutuante")
            time.sleep(6)
        if pinned()[1]:
            return True
        sh("input keyevent KEYCODE_BACK")
        open_app()
        time.sleep(3)
    return False


def part_defeito():
    """Atrás do app há uma tela transparente: no Android 17 a tela gira no meio da abertura da janela (ver atras.sh).

    Depois disso o Android passa a encostá-la na borda sempre que a tela gira, até a pessoa tocar nela. O roteiro dá
    esse toque, como a pessoa faria, e daí em diante ela tem que aparecer inteira.
    """
    print(adb("install", "-r", f"{HERE}/../../atras.apk").strip(), flush=True)
    for apk, when in ((NEW, "com a correção"), (OLD, "antes da correção")):
        sh(f"pm uninstall {P}")
        print(adb("install", "-g", apk, t=300).strip(), flush=True)
        open_app()
        time.sleep(6)
        tap("Pular")
        tap("btnRoad")  # o vídeo é mais leve que a cena 3D
        live()
        for i, how in enumerate(("fica", "fecha", "refeita e fecha", "nada")):
            name, step = f"{'2' if apk == NEW else '1'}_{i}{how[:3]}", f"{when}, {i + 1}ª vez ({how})"
            turn(None)
            sh("am force-stop teste.atras")
            if how != "nada":
                sh(f"am start -W -n teste.atras/.{'Fica' if how == 'fica' else 'Fecha'}")
            else:
                sh("input keyevent KEYCODE_HOME")
            time.sleep(2)
            open_app()
            time.sleep(4)
            if "refeita" in how:
                sh("am kill teste.atras")
            adb("logcat", "-b", "main", "-c")
            if not float_():
                check(apk == OLD, f"{step}: abre a janela")
                continue
            seen = adb("logcat", "-d", "-s", "Atras", "DashLive")
            print("  o app de trás:", *re.findall(r"Atras\s*: (.*)", seen), "|", *re.findall(r"(janela fora.*)", seen), sep="\n    ", flush=True)
            share, box, (w, h) = pinned()
            shot(f"{name}_inicio")
            info = f"{share:.0%} de {box} na tela {w, h}"
            if apk == NEW:
                check(share > 0.95, f"{step}: a janela aparece ao abrir", info)
            else:
                print(f"{'aparece' if share > 0.5 else 'NÃO APARECE'} {step}, ao abrir:", info, flush=True)
            sh("am start -a android.intent.action.VIEW_DOWNLOADS")
            time.sleep(4)  # girar no instante em que outro app abre trava a janela no Android 17 (erro dele)
            for side, pos in ((1, "deitado"), (0, "em pé")):
                turn(side)
                share, box, (w, h) = pinned()
                if share and share < 0.95:
                    shot(f"{name}_{pos[:3]}_borda")
                    print(f"  encostada na borda: {share:.0%} de {box} na tela {w, h}; um toque nela", flush=True)
                    if apk == NEW:
                        check(share > 0.1, f"{step}, outro app {pos}: dá para alcançar a janela")
                    sh(f"input tap {(max(box[0], 0) + min(box[2], w)) // 2} {(box[1] + box[3]) // 2}")
                    time.sleep(3)
                where(f"{name}_{pos[:3]}", f"{step}, outro app {pos}", apk == NEW)
            open_app()
            time.sleep(5)
            if apk == NEW:
                check(pinned()[1] is None, f"{step}: volta à tela inteira")
                alive(step)
        if apk == NEW:
            alone()


def alone():
    """Abrir sozinha ao sair do app. O emulador está em inglês, e este ajuste tem tradução."""
    turn(None)
    open_app()
    time.sleep(3)
    tap("btnSettings")
    if scroll_to("floating window when leaving"):
        tap("Salvar")
        for scale in ("1", "0"):
            for x in ("window_animation_scale", "transition_animation_scale", "animator_duration_scale"):
                sh(f"settings put global {x} {scale}")
            open_app()
            live()
            time.sleep(2)
            sh("input keyevent KEYCODE_HOME")
            time.sleep(6)
            where(f"3_sozinha_anim{scale}", f"sozinha ao sair, {'com' if scale == '1' else 'sem'} animações", True)
            shot(f"3_sozinha_anim{scale}_fim")
        alive("sozinha ao sair")
        print(*re.findall(r"janela fora da tela.*", adb("logcat", "-d", "-s", "DashLive")), sep="\n", flush=True)


# ------------------------------------------------------------------ preparo
for c in ("settings put secure immersive_mode_confirmations confirmed", "settings put system screen_off_timeout 1800000",
          "settings put global window_animation_scale 0", "settings put global transition_animation_scale 0", "svc power stayon true",
          "input keyevent KEYCODE_WAKEUP", "wm dismiss-keyguard"):
    sh(c)
size, density = ([int(x) for x in re.findall(r"\d+", sh(f"wm {x}").splitlines()[-1])] for x in ("size", "density"))
W, H, DP = max(size), min(size), density[0] / 160
TABLET = H / DP >= 600
print("Android", sh("getprop ro.build.version.release").strip(), "•", f"{W}x{H}, {density[0]} dpi •", "tablet" if TABLET else "celular", "•", PART, flush=True)
if not os.environ.get("SEM_ESPERA"):
    settle()
camera_on()
threading.Thread(target=drive, daemon=True).start()
adb("logcat", "-b", "all", "-c")
subprocess.Popen(["adb", "logcat", "-b", "main,system,crash,events"], stdout=open(f"{OUT}/logcat.txt", "w"), stderr=subprocess.DEVNULL)
globals()["part_" + PART]()
finish()
