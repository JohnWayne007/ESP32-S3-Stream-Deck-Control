# =============================================================================
#  Stream-Deck-Helper fuer den ScoreIn-PC
#  Erzeugt vom Stream-Deck-Dock (ESP32) @@ESP_IP@@ – Firmware @@FW@@
# =============================================================================
#
#  Was macht das Skript?
#    Es laeuft unsichtbar im Hintergrund und wartet auf Befehle vom ESP.
#    Die Tasten 9-13 am Stream Deck (Statusanzeige) stellen damit die
#    Windows-Lautstaerke dieses PCs ein: Mute, leiser, Anzeige, lauter, 100 %.
#
#  ANLEITUNG (einmalig auf dem PC, auf dem ScoreIn laeuft)
#  -------------------------------------------------------
#  1. Diese Datei speichern unter:
#        C:\StreamDeck\streamdeck-helper.ps1
#
#  2. Firewall freigeben – PowerShell ALS ADMINISTRATOR oeffnen und eingeben:
#        New-NetFirewallRule -DisplayName "StreamDeck Helper" -Direction Inbound -Protocol TCP -LocalPort @@PORT@@ -Action Allow -Profile Private
#     (Das WLAN muss in Windows als "Privates Netzwerk" eingestellt sein.)
#
#  3. Testweise starten – normale PowerShell:
#        powershell -ExecutionPolicy Bypass -File C:\StreamDeck\streamdeck-helper.ps1
#     Im Browser an diesem PC aufrufen:
#        http://127.0.0.1:@@PORT@@/status?key=@@KEY@@
#     Antwort z.B.: {"ok":true,"volume":45,"muted":false}
#     Hinweis: Dieser Test geht nur, wenn unten bei $Allowed auch 127.0.0.1 steht
#     (ist voreingestellt).
#
#  4. Autostart einrichten:
#     Win+R  ->  shell:startup  ->  Rechtsklick > Neu > Verknuepfung, Ziel:
#        powershell.exe -ExecutionPolicy Bypass -WindowStyle Hidden -File C:\StreamDeck\streamdeck-helper.ps1
#     Name z.B. "StreamDeck Helper". Ab der naechsten Anmeldung laeuft der Helper
#     automatisch (sofort starten: Verknuepfung doppelklicken).
#
#  5. Am Stream Deck sollte jetzt Taste 11 die Lautstaerke in % zeigen.
#     (Der ESP findet den PC ueber die ScoreIn-Verbindung zum Dock.)
#
#  Wenn es nicht klappt:
#   - Aendert sich die IP-Adresse des ESP (@@ESP_IP@@), lehnt der Helper ab.
#     Am besten im Router (z.B. FRITZ!Box) dem ESP immer dieselbe IP geben, oder
#     das Skript neu im Webinterface des ESP herunterladen.
#   - Schluessel/Port im Webinterface geaendert? Skript neu herunterladen.
#   - Beenden: Task-Manager > Details > powershell.exe beenden.
#
#  Befehle (fuer Tests im Browser, immer mit ?key=...):
#    /status  /mute  /down  /up  /max  /set?v=60
# =============================================================================

$Port    = @@PORT@@                         # muss im ESP genauso eingestellt sein
$Key     = "@@KEY@@"                        # Schluessel, wie im Webinterface des ESP
$Step    = 5                                # Schrittweite fuer + / - in Prozent
$Allowed = @("@@ESP_IP@@", "127.0.0.1")    # nur der ESP und dieser PC selbst duerfen Befehle senden

Add-Type -AssemblyName System.Web
Add-Type -TypeDefinition @"
using System;
using System.Runtime.InteropServices;

[ComImport, Guid("5CDF2C82-841E-4546-9722-0CF74078229A"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
interface IAudioEndpointVolume {
    int RegisterControlChangeNotify(IntPtr p);
    int UnregisterControlChangeNotify(IntPtr p);
    int GetChannelCount(out uint c);
    int SetMasterVolumeLevel(float l, ref Guid g);
    int SetMasterVolumeLevelScalar(float l, ref Guid g);
    int GetMasterVolumeLevel(out float l);
    int GetMasterVolumeLevelScalar(out float l);
    int SetChannelVolumeLevel(uint ch, float l, ref Guid g);
    int SetChannelVolumeLevelScalar(uint ch, float l, ref Guid g);
    int GetChannelVolumeLevel(uint ch, out float l);
    int GetChannelVolumeLevelScalar(uint ch, out float l);
    int SetMute([MarshalAs(UnmanagedType.Bool)] bool m, ref Guid g);
    int GetMute([MarshalAs(UnmanagedType.Bool)] out bool m);
}
[ComImport, Guid("D666063F-1587-4E43-81F1-B948E807363F"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
interface IMMDevice {
    int Activate(ref Guid id, int ctx, IntPtr p, [MarshalAs(UnmanagedType.IUnknown)] out object o);
}
[ComImport, Guid("A95664D2-9614-4F35-A746-DE8DB63617E6"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
interface IMMDeviceEnumerator {
    int EnumAudioEndpoints(int flow, int mask, out IntPtr devices);
    int GetDefaultAudioEndpoint(int flow, int role, out IMMDevice ep);
}
[ComImport, Guid("BCDE0395-E52F-467C-8E3D-C4579291692E")] class MMDeviceEnumerator { }

public static class PcAudio {
    // immer das aktuelle Standard-Ausgabegeraet (z.B. auch nach Kopfhoerer ein/aus)
    static IAudioEndpointVolume Vol() {
        var en = (IMMDeviceEnumerator)(new MMDeviceEnumerator());
        IMMDevice dev;
        Marshal.ThrowExceptionForHR(en.GetDefaultAudioEndpoint(0, 1, out dev));   // eRender, eMultimedia
        Guid iid = typeof(IAudioEndpointVolume).GUID;
        object o;
        Marshal.ThrowExceptionForHR(dev.Activate(ref iid, 23, IntPtr.Zero, out o)); // CLSCTX_ALL
        return (IAudioEndpointVolume)o;
    }
    public static int Volume {
        get { float v; Marshal.ThrowExceptionForHR(Vol().GetMasterVolumeLevelScalar(out v)); return (int)Math.Round(v * 100); }
        set { Guid g = Guid.Empty; float v = Math.Max(0, Math.Min(100, value)) / 100f;
              Marshal.ThrowExceptionForHR(Vol().SetMasterVolumeLevelScalar(v, ref g)); }
    }
    public static bool Muted {
        get { bool m; Marshal.ThrowExceptionForHR(Vol().GetMute(out m)); return m; }
        set { Guid g = Guid.Empty; Marshal.ThrowExceptionForHR(Vol().SetMute(value, ref g)); }
    }
}
"@

function Reply($stream, $code, $json) {
    $body = [Text.Encoding]::UTF8.GetBytes($json)
    $head = "HTTP/1.1 $code`r`nContent-Type: application/json`r`nContent-Length: $($body.Length)`r`n" +
            "Access-Control-Allow-Origin: *`r`nConnection: close`r`n`r`n"
    $h = [Text.Encoding]::ASCII.GetBytes($head)
    $stream.Write($h, 0, $h.Length)
    $stream.Write($body, 0, $body.Length)
}

function State() {
    '{"ok":true,"volume":' + [PcAudio]::Volume + ',"muted":' + ([PcAudio]::Muted.ToString().ToLower()) + '}'
}

$listener = New-Object System.Net.Sockets.TcpListener([System.Net.IPAddress]::Any, $Port)
$listener.Start()
Write-Host "Stream-Deck-Helper laeuft auf Port $Port, erlaubt: $($Allowed -join ', ')  (Strg+C beendet)"

while ($true) {
    $client = $listener.AcceptTcpClient()
    try {
        $client.ReceiveTimeout = 3000
        $peer   = $client.Client.RemoteEndPoint.Address.ToString()
        $stream = $client.GetStream()
        $reader = New-Object System.IO.StreamReader($stream)
        $line   = $reader.ReadLine()                       # z.B. "GET /up?key=... HTTP/1.1"
        if (-not $line) { continue }
        $target = ($line -split " ")[1]
        $path   = ($target -split "\?")[0].Trim("/").ToLower()
        $query  = [System.Web.HttpUtility]::ParseQueryString((($target -split "\?", 2) + "")[1])

        if ($Allowed.Count -gt 0 -and $peer -notin $Allowed) { Reply $stream "403 Forbidden" '{"ok":false,"error":"nicht erlaubt"}'; continue }
        if ($query["key"] -ne $Key)                          { Reply $stream "403 Forbidden" '{"ok":false,"error":"falscher Schluessel"}'; continue }

        switch ($path) {
            "status" { }
            "mute"   { [PcAudio]::Muted = -not [PcAudio]::Muted }
            "down"   { [PcAudio]::Volume = [PcAudio]::Volume - $Step }
            "up"     { [PcAudio]::Muted = $false; [PcAudio]::Volume = [PcAudio]::Volume + $Step }
            "max"    { [PcAudio]::Muted = $false; [PcAudio]::Volume = 100 }
            "set"    { [PcAudio]::Volume = [int]$query["v"] }
            default  { $path = "" }
        }
        if (-not $path) { Reply $stream "404 Not Found" '{"ok":false,"error":"unbekannter Befehl"}'; continue }
        if ($path -ne "status") { Write-Host ("{0:HH:mm:ss} {1} von {2}" -f (Get-Date), $path, $peer) }
        Reply $stream "200 OK" (State)
    } catch {
        try { Reply $stream "500 Internal Server Error" ('{"ok":false,"error":"' + ($_.Exception.Message -replace '"', "'") + '"}') } catch { }
    } finally {
        $client.Close()
    }
}
