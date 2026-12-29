#!/bin/sh
# Opens the app on an emulator and starts recording against a radio that is not there.
set -eu
app=com.pt2vhf.meshanalyzer
mkdir -p smoke
# On a failure, tells which step it was and what the phone was going through, as adb may fail without a word.
finish() {
    status=$?
    set +e
    trap - EXIT
    adb logcat -d > smoke/logcat.txt
    echo "Step: $step. Status: $status. Reading the log: $?."
    if [ $status != 0 ]; then
        adb devices
        adb shell 'cat /proc/uptime; free -m; getprop sys.boot_completed; pidof system_server adbd'
        grep -aiE 'beginning of crash|FATAL|tombstone|lowmemorykiller|am_crash|WATCHDOG|adbd|signal [0-9]+ ' smoke/logcat.txt | tail -40
        tail -60 smoke/logcat.txt
    fi
    exit $status
}
step=start
trap finish EXIT
# Right after the boot, the emulator's connection may close while adb restarts as root.
for _ in $(seq 10); do
    adb root || true
    adb wait-for-device
    if [ "$(adb shell id -u)" = 0 ]; then break; fi
    sleep 3
done
[ "$(adb shell id -u)" = 0 ]
adb install app.apk
for p in ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION BLUETOOTH_SCAN BLUETOOTH_CONNECT POST_NOTIFICATIONS; do
    adb shell pm grant $app android.permission.$p
done
# On a slow emulator the launcher may stop answering, and Android's dialog about it would cover this app. The log still
# tells when it is this app that fails.
adb shell settings put global hide_error_dialogs 1
adb emu geo fix -47.8828 -15.7939
# Opens the app with the test radio and the given extra settings.
open_with() {
    # The emulator's connection may drop for a moment on a busy machine.
    adb wait-for-device
    adb shell am force-stop $app
    cat > prefs.xml <<X
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map><string name="radio">AA:BB:CC:DD:EE:FF</string><string name="radio_name">Teste</string><boolean name="share" value="false" />$1</map>
X
    # A release build does not allow run-as, so root writes the file and hands it to the app.
    data=/data/data/$app
    adb shell mkdir -p $data/shared_prefs
    adb push prefs.xml $data/shared_prefs/settings.xml
    adb shell "chown -R \$(stat -c %u:%g $data) $data/shared_prefs && restorecon -R $data/shared_prefs"
    # A dialog from before the setting above goes away with the launcher, which starts again by itself.
    adb shell am force-stop com.google.android.apps.nexuslauncher
    adb shell am start -W -n $app/.MainActivity
    sleep 2
    adb exec-out screencap -p > smoke/splash.png
    # The opening screen goes away by itself.
    sleep 25
}

# Taps the centre of what is called $1, from its bounds="[x1,y1][x2,y2]".
tap() {
    step="tap $1"
    adb wait-for-device
    adb shell uiautomator dump /sdcard/ui.xml && adb pull /sdcard/ui.xml smoke/ui.xml
    xy=$(python3 - "$1" <<'P'
import re, sys, xml.etree.ElementTree as e
nodes = list(e.parse('smoke/ui.xml').iter('node'))
n = next((n for n in nodes if sys.argv[1] in (n.get('text'), n.get('content-desc'))), None)
if n is None:
    sys.exit(f"{sys.argv[1]!r} is not on screen: " + ' | '.join(f"{n.get('package')}: {n.get('text')}" for n in nodes if n.get('text')))
a, b, c, d = map(int, re.findall(r'\d+', n.get('bounds')))
print((a + c) // 2, (b + d) // 2)
P
)
    adb shell input tap $xy
    sleep 8
}

scroll() {
    adb shell input swipe 540 1500 540 1000 600
    sleep 2
}

# Taps what is called $1 in a dialog, scrolling down to it.
reach() {
    for _ in $(seq 20); do
        adb shell uiautomator dump /sdcard/ui.xml && adb pull /sdcard/ui.xml smoke/ui.xml
        if grep -qF "\"$1\"" smoke/ui.xml; then break; fi
        scroll
    done
    tap "$1"
}

screen_has() {
    adb shell uiautomator dump /sdcard/ui.xml && adb pull /sdcard/ui.xml smoke/ui.xml
    grep -q "$1" smoke/ui.xml || { echo "$1 is not on screen"; grep -o 'text="[^"]*"' smoke/ui.xml; exit 1; }
}

check_recording() {
    adb wait-for-device
    adb exec-out screencap -p > "smoke/$1.png"
    adb shell dumpsys activity services $app | tee smoke/services.txt | grep -q 'isForeground=true'
    adb shell pidof $app
    if adb logcat -d | grep -A20 "FATAL EXCEPTION\|ANR in $app"; then exit 1; fi
}

# First use: the three notices, then the recording starts.
open_with ''
adb exec-out screencap -p > smoke/notice-radio.png
tap 'Continuar'
adb exec-out screencap -p > smoke/notice-active.png
tap 'Ligar (recomendado)'
adb exec-out screencap -p > smoke/notice-location.png
tap 'Aceitar (recomendado)'
check_recording first

# Coverage about 60 km across, and a place far away where nothing was heard, which is not part of it.
adb shell am force-stop $app
db=/data/data/$app/databases
now=$(date +%s)000
since=$((now - 4 * 3600000))
cat > seed.sql <<X
INSERT INTO sample (time, lat, lon, acc, rssi, snr, margin, hops, preset, queued, heard_back) VALUES
($since, -15.55, -48.15, 5, -90, 8, 25, 0, 'LONG_FAST', 0, 0), ($((since + 7200000)), -15.80, -47.88, 5, -110, -5, 12, 0, 'LONG_FAST', 0, 1),
($now, -16.05, -47.65, 5, -120, -15, 2, 1, 'LONG_FAST', 0, 0), ($now, -10.0, -40.0, 5, NULL, NULL, NULL, NULL, 'LONG_FAST', 0, 0);
INSERT INTO passed VALUES (-3160, -9215), (-3161, -9215), (-3161, -9214);
X
cat > mesh.sql <<X
INSERT INTO node (num, heard, long_name, short_name, hardware, role, lat, lon, altitude, battery, voltage, snr, hops, mqtt) VALUES (33, $now, 'Repetidor Teste', 'REP', 'RAK4631', 'ROUTER', -15.79, -47.88, 1100, 87, 4.0, 6.25, 0, 0),
(50, $now, 'Outro nó', 'OUT', 'T_BEAM', 'CLIENT', -15.77, -47.87, NULL, 55, 3.8, NULL, 2, 0);
INSERT INTO link VALUES (33, 50, 'NEIGHBOR', 3.0, $now, 2);
X
adb push seed.sql mesh.sql /data/local/tmp/
adb shell "sqlite3 $db/samples.db < /data/local/tmp/seed.sql && sqlite3 $db/mesh.db < /data/local/tmp/mesh.sql && chown -R \$(stat -c %u:%g $db) $db && restorecon -R $db"

# With radios that have worked before, recording starts by itself.
open_with '<boolean name="accepted" value="true" /><int name="own_node" value="1" /><string name="known_radios">AA:BB:CC:DD:EE:FF Teste&#10;AA:BB:CC:DD:EE:00 Outro</string><int name="log_node_AA:BB:CC:DD:EE:FF" value="1" /><int name="log_sf_AA:BB:CC:DD:EE:FF" value="11" /><string name="log_preset_AA:BB:CC:DD:EE:FF">LONG_FAST</string>'
# Who used the app before is asked about the test signals, and told that the colours changed.
tap 'Ligar (recomendado)'
tap 'Entendi'
check_recording again
adb exec-out screencap -p > smoke/map.png
tap 'Enquadrar os nós'
adb exec-out screencap -p > smoke/framed.png
tap 'Minha posição'
adb exec-out screencap -p > smoke/followed.png
tap 'Girar no sentido do deslocamento'
adb exec-out screencap -p > smoke/heading.png
tap 'Manter o norte para cima'
tap 'Conexão'
adb exec-out screencap -p > smoke/connection.png
reach 'Meu sinal'
adb exec-out screencap -p > smoke/signal.png
tap 'Fechar'
tap 'Conexão'
reach 'Minhas estatísticas'
adb exec-out screencap -p > smoke/stats.png
tap 'Fechar'
tap 'Conexão'
reach 'Histórico'
adb exec-out screencap -p > smoke/history.png
tap 'RSSI -110 dBm, SNR -5.0 dB'
adb exec-out screencap -p > smoke/picked.png
# Close to the phone, so that the region to download below is small.
tap 'Minha posição'
tap 'Configurações'
adb exec-out screencap -p > smoke/settings.png
tap 'Mapeamento'
adb exec-out screencap -p > smoke/mapping.png
reach 'Criar no centro do mapa'
tap 'Raio de 200 m'
adb exec-out screencap -p > smoke/private.png
tap 'Criar'
screen_has 'Área 1, raio de 200 m'
reach 'Som ao ouvir a rede'
tap 'Voltar'
tap 'Mapa'
adb exec-out screencap -p > smoke/map-options.png
reach 'Cores para daltônicos'
reach 'Baixar a região da tela'
# The light map and the dark one.
sleep 75
adb exec-out screencap -p > smoke/offline.png
screen_has '1 região baixada'
tap 'Voltar'
tap 'Retenções'
adb exec-out screencap -p > smoke/kept.png
screen_has 'Nós (2)'
tap 'Voltar'
tap 'Configurar o rádio'
screen_has 'Conecte o rádio para ler'
tap 'Voltar'
tap 'Cópia de segurança'
adb exec-out screencap -p > smoke/backup.png
screen_has 'Salvar uma cópia'
tap 'Voltar'
tap 'Sistema'
tap 'Escuro'
tap 'Manter a tela ligada'
adb exec-out screencap -p > smoke/system.png
tap 'Fechar'
adb exec-out screencap -p > smoke/dark.png
screen_has 'Procurando os rádios'
adb shell dumpsys window | grep -q 'KEEP_SCREEN_ON'

tap 'Configurações'
tap 'Conexões'
screen_has 'Nenhum rádio ligado por perto ainda.'
tap 'Procurar outro rádio'
adb exec-out screencap -p > smoke/radios.png
screen_has 'Procurar outro rádio'
tap 'Fechar'
tap 'Conexão'
reach 'Trocar rádio (Bluetooth ou USB)'
screen_has 'Cabo USB'
tap 'Cancelar'

# The other screens, with a node that the database already had.
tap 'Ver no mapa'
adb exec-out screencap -p > smoke/layers.png
tap 'Fechar'
tap 'Nós'
adb exec-out screencap -p > smoke/nodes.png
tap 'Repetidores'
adb exec-out screencap -p > smoke/repeaters.png
screen_has 'rotas: 0'
tap 'Fechar'
tap 'Repetidor Teste'
adb exec-out screencap -p > smoke/node.png
screen_has 'Perguntar ao nó'
tap 'Denunciar'
adb exec-out screencap -p > smoke/report.png
screen_has 'Bloquear também'
tap 'Cancelar'
tap 'Bloquear'
adb exec-out screencap -p > smoke/block.png
tap 'Bloquear'
screen_has 'Bloqueado: o que'
tap 'Desbloquear'
tap 'Gráficos'
adb exec-out screencap -p > smoke/charts.png
tap 'Fechar'
tap 'Análise de enlace'
adb exec-out screencap -p > smoke/link.png
tap 'Consultar o relevo e analisar'
# The ground comes from the internet.
sleep 10
adb exec-out screencap -p > smoke/link-map.png
tap 'Ver o resultado'
adb exec-out screencap -p > smoke/link-result.png
screen_has 'Azimute'
tap 'Fechar'
tap 'Fechar'
tap 'Ferramentas'
adb exec-out screencap -p > smoke/tools.png
tap 'Melhor lugar para um nó'
tap 'Usar a área da tela'
tap 'Procurar os pontos altos'
sleep 10
adb exec-out screencap -p > smoke/places.png
tap 'Ver a lista'
adb exec-out screencap -p > smoke/places-list.png
screen_has 'de altitude'
tap 'Fechar'
tap 'Fechar'
tap 'Ferramentas'
tap 'Relevo com corte'
sleep 5
adb exec-out screencap -p > smoke/relief.png
screen_has 'Relevo acima de 1000 m'
tap 'Nós'
tap 'Repetidor Teste'
tap 'Ver no mapa'
adb exec-out screencap -p > smoke/node-on-map.png
tap 'Mensagens'
adb exec-out screencap -p > smoke/messages.png
# Nobody wrote anything yet, so the node is only among those to start with.
screen_has 'Nenhuma mensagem ainda'
tap 'Nova conversa'
tap 'Outro nó'
adb exec-out screencap -p > smoke/conversation.png
screen_has 'O rádio desta conversa não está conectado'
tap 'Ler as regras'
adb exec-out screencap -p > smoke/rules.png
tap 'Aceitar'
screen_has '0 de '
tap 'Voltar'
tap 'Configurações'
screen_has 'Conexões'
tap 'Fechar'
tap 'Tráfego'
adb exec-out screencap -p > smoke/traffic.png
tap 'Mapa'

adb shell input keyevent BACK
sleep 3
adb exec-out screencap -p > smoke/quit.png
tap 'Sair'
step='after quitting'
adb wait-for-device
# Read apart from the check, so that adb failing does not pass for an app that is gone.
adb shell dumpsys activity services $app > smoke/services.txt
if grep -q 'isForeground=true' smoke/services.txt; then echo 'Still recording after quitting'; exit 1; fi
adb shell dumpsys activity recents > smoke/recents.txt
if grep -q "Recent #.*$app" smoke/recents.txt; then echo 'Still open after quitting'; exit 1; fi
