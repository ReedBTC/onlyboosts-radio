# Silent Audio

Listener tests on the emulator never fetch a real song: OP3 and podtrac count every fetch as a download for the
artist. `serve.py` serves a silent WAV with Range support (206), and debug builds play it in place of every song.

```
python3 tools/silent-audio/serve.py 8737 45          # port, seconds per "song"
E=<serial of onlyboosts-api36>                        # adb -s <serial> emu avd name, never a hard-coded 5554
adb -s $E reverse tcp:8737 tcp:8737
adb -s $E shell "am start -n social.onlyboosts.app.debug/social.onlyboosts.app.MainActivity --es debug_audio http://127.0.0.1:8737/silent.wav"
```

Release builds ignore the extra, and only debug builds may use plain http to 127.0.0.1 (`app/src/debug`).

A debug build remembers the address across restarts, so a resume after the process died (the system's resume card,
a headset button) plays the silent file too. `--es debug_audio off` clears it.
