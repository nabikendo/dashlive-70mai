"""A200 de mentira para o Android emulado: comandos HTTP na porta 80 e vídeo RTSP (H.264 por TCP) na 554.

No emulador, o gateway do Wi-Fi é 10.0.2.2, que é esta máquina: o app acha a câmera como no carro.
Uso: a200.py <video.h264> <registro.txt>
"""
import base64
import json
import random
import re
import socket
import sys
import threading
import time

LOG = open(sys.argv[2], "a", buffering=1)
state = {"rear": 0}


def log(*a):
    print(time.strftime("%H:%M:%S"), *a, file=LOG)


nals = [n for n in re.split(b"\x00\x00\x00\x01|\x00\x00\x01", open(sys.argv[1], "rb").read()) if n]
kind = lambda n: n[0] & 31
sps = next(n for n in nals if kind(n) == 7)
pps = next(n for n in nals if kind(n) == 8)
frames, cur = [], []
for n in nals:
    if kind(n) in (6, 9):
        continue
    has_image = any(kind(x) in (1, 5) for x in cur)
    if has_image and (kind(n) == 7 or kind(n) in (1, 5) and n[1] & 0x80):
        frames.append(cur)
        cur = []
    cur.append(n)
frames.append(cur)


def http(s):
    try:
        request = s.recv(4096).decode("latin1").split("\r\n")[0]
        log("HTTP", request)
        result = {}
        if "setwifistream" in request:
            state["rear"] = 1 if "&-sensor=1" in request else 0
        elif "getdvrstate" in request:
            result = {"rec": "1", "backcam": "1", "sensor": str(state["rear"]), "parking": "0", "timelapse": "0"}
        elif "getdeviceattr" in request:
            result = {"name": "70mai A200", "model": "DR2210", "softversion": "1.5.61ww"}
        body = json.dumps({"ResultCode": "0", "ResultMessage": "", "Result": result})
        s.sendall(f"HTTP/1.0 200 OK\r\nContent-Type: application/json\r\nContent-Length: {len(body)}\r\n\r\n{body}".encode())
    except OSError as e:
        log("HTTP erro", e)
    finally:
        s.close()


def play(s, stop):
    seq, ts, i, t0 = random.randrange(60000), random.randrange(1 << 31), 0, time.time()

    def packet(payload, last):
        nonlocal seq
        head = bytes([0x80, (0x80 if last else 0) | 96]) + (seq & 0xFFFF).to_bytes(2, "big") + (ts & 0xFFFFFFFF).to_bytes(4, "big") + b"\1\1\1\1"
        seq += 1
        s.sendall(b"$\0" + (len(head) + len(payload)).to_bytes(2, "big") + head + payload)

    try:
        while not stop.is_set():
            frame = frames[i % len(frames)]
            for k, n in enumerate(frame):
                last = k == len(frame) - 1
                if len(n) <= 1400:
                    packet(n, last)
                    continue
                parts = [n[j:j + 1398] for j in range(1, len(n), 1398)]
                for j, p in enumerate(parts):
                    flag = 0x80 if j == 0 else 0x40 if j == len(parts) - 1 else 0
                    packet(bytes([n[0] & 0xE0 | 28, flag | n[0] & 31]) + p, last and j == len(parts) - 1)
            i += 1
            ts += 3000
            time.sleep(max(0, t0 + i / 30 - time.time()))
    except OSError as e:
        log("RTSP parou no quadro", i, e)


def rtsp(s):
    f, stop = s.makefile("rb"), threading.Event()
    try:
        while line := f.readline():
            request, cseq = line.decode("latin1").strip(), "CSeq: 0"
            while h := f.readline().decode("latin1").strip():
                if h.lower().startswith("cseq"):
                    cseq = h
            log("RTSP", request)
            body, extra = "", ""
            if request.startswith("DESCRIBE"):
                sets = ",".join(base64.b64encode(x).decode() for x in (sps, pps))
                body = ("v=0\r\nm=video 0 RTP/AVP 96\r\na=rtpmap:96 H264/90000\r\n"
                        f"a=fmtp:96 packetization-mode=1;sprop-parameter-sets={sets}\r\na=control:track1\r\n")
                extra = "Content-Type: application/sdp\r\n"
            elif request.startswith("SETUP"):
                extra = "Transport: RTP/AVP/TCP;unicast;interleaved=0-1\r\n"
            s.sendall(f"RTSP/1.0 200 OK\r\n{cseq}\r\nSession: 7\r\n{extra}Content-Length: {len(body)}\r\n\r\n{body}".encode())
            if request.startswith("PLAY"):
                threading.Thread(target=play, args=(s, stop), daemon=True).start()
    except OSError as e:
        log("RTSP erro", e)
    stop.set()
    s.close()


def serve(port, answer):
    server = socket.socket()
    server.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    server.bind(("127.0.0.1", port))
    server.listen(20)
    while True:
        threading.Thread(target=answer, args=(server.accept()[0],), daemon=True).start()


log("câmera ligada:", len(frames), "quadros")
threading.Thread(target=serve, args=(80, http), daemon=True).start()
serve(554, rtsp)
