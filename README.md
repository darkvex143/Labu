# NOVA - voice-to-voice Gemini Live assistant (Termux)

## Setup
    pkg update && pkg install python termux-api
    unzip nova.zip && cd nova
    python main.py          # or: sh run.sh
Open http://localhost:8765 in Chrome/Firefox on the phone (localhost allows the mic).
Tap **settings**, paste one Gemini API key per line, Save. Tap **on/off** and talk.

## Files
- main.py       tiny stdlib server + tool executor + SQLite
- index.html    whole UI (orb, wires, AudioStreamer, LiveSession)
- config.json   API keys (multi, auto-rotate on failure), model, voice, system prompt, permissions
- data.db       memory / brain / chats / tasks

## Voice commands (tools)
list/read/write/create/rename/delete files, create folder, open file/url/folder, web search,
system info, run shell command, memory, brain, tasks.
write/create/rename/delete/run ask Allow/Deny on screen (turn on auto_allow in settings to skip).

## Notes
- Server binds 127.0.0.1 only. Keys are stored in plain text in config.json.
- Gemini SDK loads from esm.sh (needs internet); change sdk_url in settings to self-host.
- Wires light yellow while a tool runs, green on success, red on error.
