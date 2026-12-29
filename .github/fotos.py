"""Tira as fotos do app para a ficha do Google Play, no emulador, com uma rede inventada em Brasília."""
import math
import pathlib
import random
import re
import subprocess
import time
import xml.etree.ElementTree as xml

APP = "com.pt2vhf.meshanalyzer"
DATA = f"/data/data/{APP}"
OUT = pathlib.Path("fotos")
RADIO = "AA:BB:CC:DD:EE:FF"
LAT, LON = -15.7939, -47.8828
OWN = 0x433A1B20
HOUR = 3_600_000


def adb(*args, **more):
    return subprocess.run(["adb", *args], check=True, **more)


def shell(command):
    return subprocess.run(["adb", "shell", command], check=True, stdout=subprocess.PIPE, text=True).stdout


def press(node):
    left, top, right, bottom = map(int, re.findall(r"\d+", node.get("bounds")))
    shell(f"input tap {(left + right) // 2} {(top + bottom) // 2}")


def screen():
    for _ in range(10):
        shell("uiautomator dump /sdcard/ui.xml")
        text = shell("cat /sdcard/ui.xml")
        if "<node" in text:
            nodes = list(xml.fromstring(text[text.index("<hierarchy"):]).iter("node"))
            # The emulator is slow, and Android offers to close what takes long to answer.
            wait = next((n for n in nodes if n.get("resource-id") == "android:id/aerr_wait"), None)
            if wait is None:
                return nodes
            press(wait)
        time.sleep(3)
    raise SystemExit("A tela não pôde ser lida")


def tap(name, wait=6):
    for _ in range(8):
        nodes = screen()
        node = next((n for n in nodes if name in (n.get("text"), n.get("content-desc"))), None)
        if node is not None:
            press(node)
            time.sleep(wait)
            return
        shell("input swipe 540 1300 540 800 600")
        time.sleep(2)
    raise SystemExit(f"{name!r} não está na tela: " + " | ".join(n.get("text") for n in nodes if n.get("text")))


def photo(name):
    screen()
    # Again each time, as the bar forgets it when the emulator restarts it.
    for order in ("enter", "clock -e hhmm 0900", "battery -e level 100 -e plugged false", "notifications -e visible false",
                  "network -e wifi show -e level 4 -e fully true", "network -e mobile hide"):
        shell(f"am broadcast -a com.android.systemui.demo -e command {order}")
    time.sleep(1)
    with open(OUT / f"{name}.png", "wb") as file:
        adb("exec-out", "screencap", "-p", stdout=file)
    print("Foto:", name, flush=True)


def open_app(theme):
    shell(f"am force-stop {APP}")
    prefs = f"""<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map><string name="radio">{RADIO}</string><string name="radio_name">Meu rádio</string>
<string name="known_radios">{RADIO} Meu rádio</string><int name="log_node_{RADIO}" value="{OWN}" /><int name="log_sf_{RADIO}" value="11" />
<string name="log_preset_{RADIO}">LONG_FAST</string><int name="own_node" value="{OWN}" /><string name="map_theme">{theme}</string>
<boolean name="accepted" value="true" /><boolean name="active_mode" value="false" /><boolean name="share" value="false" />
<boolean name="show_public" value="false" /><boolean name="heat_told" value="true" /><boolean name="rules_accepted" value="true" /></map>"""
    pathlib.Path("prefs.xml").write_text(prefs, encoding="utf-8")
    shell(f"mkdir -p {DATA}/shared_prefs")
    adb("push", "prefs.xml", f"{DATA}/shared_prefs/settings.xml")
    shell(f"chown -R $(stat -c %u:%g {DATA}) {DATA}/shared_prefs && restorecon -R {DATA}/shared_prefs")
    shell(f"am start -W -n {APP}/.MainActivity")
    time.sleep(30)


def text(value):
    return "NULL" if value is None else "'" + value.replace("'", "''") + "'" if isinstance(value, str) else str(value)


def insert(table, columns, rows):
    return f"INSERT OR REPLACE INTO {table} ({columns}) VALUES\n" + ",\n".join("(" + ", ".join(map(text, r)) + ")" for r in rows) + ";\n"


def seed():
    chance = random.Random(7)
    now = int(time.time() * 1000)
    # number, name, short name, hardware, role, latitude, longitude, altitude, battery, volts, SNR, hops, minutes since heard
    network = [
        (OWN, "Meu rádio", "EU", "HELTEC_V3", "CLIENT", LAT, LON, 1080, 82, 4.02, None, 0, 0),
        (0x2B4C1101, "Repetidor Torre Digital", "TORR", "RAK4631", "ROUTER", -15.6994, -47.8297, 1215, 100, 4.17, 7.25, 0, 3),
        (0x2B4C1102, "Repetidor Colorado", "COLO", "RAK4631", "ROUTER", -15.6712, -47.8561, 1240, 96, 4.11, 4.5, 0, 6),
        (0x2B4C1103, "Lago Sul", "LSUL", "HELTEC_V3", "CLIENT", -15.8412, -47.8702, 1050, 71, 3.92, 5.75, 0, 9),
        (0x2B4C1104, "Asa Norte", "ASAN", "T_ECHO", "CLIENT", -15.7612, -47.8811, 1060, 64, 3.87, 9.5, 0, 2),
        (0x2B4C1105, "Sudoeste", "SUDO", "TBEAM", "CLIENT", -15.7994, -47.9251, 1110, 58, 3.82, 6.0, 0, 14),
        (0x2B4C1106, "Guará", "GUAR", "HELTEC_V3", "CLIENT", -15.8241, -47.9812, 1120, 90, 4.06, -2.25, 1, 21),
        (0x2B4C1107, "Águas Claras", "AGCL", "T_DECK", "CLIENT", -15.8391, -48.0262, 1150, 47, 3.76, -6.5, 1, 33),
        (0x2B4C1108, "Taguatinga", "TAGU", "TBEAM", "CLIENT", -15.8332, -48.0561, 1190, 77, 3.96, -9.0, 2, 48),
        (0x2B4C1109, "Sensor Jardim Botânico", "SENS", "RAK4631", "SENSOR", -15.8721, -47.8302, 1130, 88, 4.04, 1.75, 1, 12),
        (0x2B4C110A, "Bicicleta", "BIKE", "TRACKER_T1000_E", "TRACKER", -15.8093, -47.8652, 1010, 39, 3.70, 8.25, 0, 5),
        (0x2B4C110B, "Sobradinho", "SOBR", "HELTEC_V3", "CLIENT", -15.6521, -47.7901, 1190, 69, 3.90, -4.0, 1, 190),
    ]
    number = {row[2]: row[0] for row in network}
    mesh = insert(
        "node", "num, long_name, short_name, hardware, role, lat, lon, altitude, battery, voltage, snr, hops, heard, mqtt",
        [(*row[:12], now - row[12] * 60_000, 0) for row in network],
    )
    links = [
        ("EU", "TORR", "DIRECT", 7.25), ("EU", "COLO", "DIRECT", 4.5), ("EU", "LSUL", "DIRECT", 5.75), ("EU", "ASAN", "DIRECT", 9.5),
        ("EU", "SUDO", "DIRECT", 6.0), ("EU", "BIKE", "DIRECT", 8.25), ("TORR", "COLO", "NEIGHBOR", 9.0), ("TORR", "SOBR", "NEIGHBOR", 3.5),
        ("SUDO", "GUAR", "NEIGHBOR", 4.25), ("GUAR", "AGCL", "NEIGHBOR", 6.5), ("AGCL", "TAGU", "NEIGHBOR", 7.75),
        ("LSUL", "SENS", "NEIGHBOR", 5.0), ("TORR", "ASAN", "NEIGHBOR", 6.75),
    ]
    mesh += insert("link", "a, b, kind, snr, seen, times", [(number[a], number[b], kind, snr, now - 600_000, 12) for a, b, kind, snr in links])
    mesh += insert("note", "num, nickname, favorite", [(number["TORR"], None, 1), (number["ASAN"], None, 1)])
    mesh += insert("channel", "radio, idx, name", [(OWN, 0, "LongFast")])
    talk = [
        ("ASAN", None, "Bom dia! Alguém na escuta?", "RECEIVED", 52), ("EU", None, "Bom dia! Chegando bem aqui no centro.", "REPEATED", 50),
        ("LSUL", None, "Lago Sul na escuta 👍", "RECEIVED", 47), ("BIKE", None, "Saindo para pedalar no Parque da Cidade", "RECEIVED", 31),
        ("EU", None, "Boa! Acompanho você pelo mapa.", "REPEATED", 29), ("TAGU", None, "Taguatinga ouvindo pelo repetidor.", "RECEIVED", 11),
        ("ASAN", "ASAN", "O repetidor da torre está ótimo hoje.", "RECEIVED", 20), ("EU", "ASAN", "Sim! SNR de 7 dB aqui.", "DELIVERED", 18),
    ]
    mesh += insert(
        "message", "radio, time, channel, peer, sender, packet_id, text, reaction, delivery, unread",
        [(OWN, now - m * 60_000, 0, number.get(p), number[s], 1000 + i, t, 0, d, 0) for i, (s, p, t, d, m) in enumerate(talk)],
    )
    signs = [(n, now // HOUR - h) for n in (0, number["TORR"], number["COLO"]) for h in range(48) if n != number["COLO"] or h % 9]
    mesh += insert("sign", "num, hour", signs)

    # Drives around the centre, a reading about every 50 m. The more of them pass by a place, the warmer its colour.
    stops = [(LAT, LON), (-15.7801, -47.8902), (-15.7655, -47.8840), (-15.7560, -47.8905), (-15.7702, -47.8985), (-15.7850, -47.9080),
             (-15.7990, -47.9210), (-15.8080, -47.9100), (-15.8010, -47.8960), (-15.8130, -47.8900), (-15.8230, -47.8990), (-15.8165, -47.8790),
             (-15.8020, -47.8700), (LAT, LON)]
    drives = [stops, stops[:9], stops[:6], stops[:4], stops[:3], stops[7:], stops[10:], stops[11:], stops[12:]]
    readings = []
    for drive, path in enumerate(drives):
        start, passed = now - 3 * HOUR - drive * 24 * HOUR, set()
        taken = []
        for (lat1, lon1), (lat2, lon2) in zip(path, path[1:]):
            steps = int(math.hypot(lat2 - lat1, lon2 - lon1) * 111_000 / 50)
            for i in range(steps):
                lat, lon = lat1 + (lat2 - lat1) * i / steps, lon1 + (lon2 - lon1) * i / steps
                margin = round(max(0.5, 10 + 9 * math.sin(lat * 520) * math.cos(lon * 430) + chance.uniform(-2, 2)), 1)
                # The app counts a pass once in each square of about 220 m.
                row = math.floor(lat / 0.002)
                place = row, math.floor(lon * math.cos(math.radians((row + 0.5) * 0.002)) / 0.002)
                begins = int(place not in passed)
                passed.add(place)
                taken.append((start + len(taken) * 9000, round(lat, 6), round(lon, 6), 6, int(-122 + margin * 1.6), round(margin - 17.5, 1), margin, 0, "LONG_FAST", 0, 0, begins))
        readings = taken + readings
    samples = insert("sample", "time, lat, lon, acc, rssi, snr, margin, hops, preset, queued, heard_back, begins", readings)
    for name, sql in (("mesh", mesh), ("samples", samples)):
        pathlib.Path(f"{name}.sql").write_text(sql, encoding="utf-8")
        adb("push", f"{name}.sql", "/data/local/tmp/")
        shell(f"sqlite3 {DATA}/databases/{name}.db < /data/local/tmp/{name}.sql")
    shell(f"chown -R $(stat -c %u:%g {DATA}) {DATA}/databases && restorecon -R {DATA}/databases")


def main():
    OUT.mkdir(exist_ok=True)
    for _ in range(10):
        subprocess.run(["adb", "root"])
        adb("wait-for-device")
        if subprocess.run(["adb", "shell", "id -u"], stdout=subprocess.PIPE, text=True).stdout.strip() == "0":
            break
        time.sleep(3)
    adb("install", "app.apk")
    for permission in ("ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION", "BLUETOOTH_SCAN", "BLUETOOTH_CONNECT", "POST_NOTIFICATIONS"):
        # Not every version of Android has them all.
        subprocess.run(["adb", "shell", f"pm grant {APP} android.permission.{permission}"])
    subprocess.run(["adb", "shell", f"cmd locale set-app-locales {APP} --user 0 --locales pt-BR"])
    shell("settings put global hide_error_dialogs 1")
    # The Play Store takes 9:16 pictures, and a status bar with nothing of the emulator in it.
    shell("wm size 1080x1920 && settings put global sysui_demo_allowed 1")
    adb("emu", "geo", "fix", str(LON), str(LAT))
    open_app("LIGHT")
    shell(f"am force-stop {APP}")
    seed()
    open_app("LIGHT")
    tap("Enquadrar os nós", 15)
    photo("mapa")
    # Two double taps bring the coverage around the radio closer.
    for _ in range(2):
        shell("input tap 620 960 && input tap 620 960")
        time.sleep(3)
    time.sleep(10)
    photo("cobertura")
    tap("Nós")
    photo("nos")
    tap("Repetidor Torre Digital")
    photo("no")
    tap("Análise de enlace")
    tap("Consultar o relevo e analisar", 15)
    tap("Ver o resultado")
    photo("enlace")
    tap("Fechar")
    tap("Fechar")
    tap("Mensagens")
    photo("conversas")
    tap("Canal LongFast")
    photo("mensagens")
    open_app("DARK")
    tap("Enquadrar os nós", 15)
    photo("mapa-escuro")


main()
