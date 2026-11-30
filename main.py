#!/usr/bin/env python3
"""NOVA backend - stdlib only, Termux friendly. Serves index.html, config, SQLite, and tool execution."""
import html, json, os, platform, re, shutil, sqlite3, subprocess, sys, time, urllib.parse, urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

B = os.path.dirname(os.path.abspath(__file__))
CFG, DB, PAGE = (os.path.join(B, f) for f in ("config.json", "data.db", "index.html"))
TABLES = {"memory": ("key", "value"), "brain": ("topic", "content"), "chats": ("role", "text"), "tasks": ("title",)}


def load_cfg():
    with open(CFG, encoding="utf-8") as f:
        return json.load(f)


def save_cfg(c):
    t = CFG + ".tmp"
    with open(t, "w", encoding="utf-8") as f:
        json.dump(c, f, indent=2, ensure_ascii=False)
    os.replace(t, CFG)


def q(sql, args=()):
    c = sqlite3.connect(DB)
    c.row_factory = sqlite3.Row
    try:
        cur = c.execute(sql, args)
        rows = [dict(r) for r in cur.fetchall()]
        c.commit()
        return rows, cur.lastrowid
    finally:
        c.close()


def init_db():
    c = sqlite3.connect(DB)
    c.executescript(
        """CREATE TABLE IF NOT EXISTS memory(id INTEGER PRIMARY KEY,key TEXT,value TEXT,ts REAL);
CREATE TABLE IF NOT EXISTS brain(id INTEGER PRIMARY KEY,topic TEXT,content TEXT,ts REAL);
CREATE TABLE IF NOT EXISTS chats(id INTEGER PRIMARY KEY,role TEXT,text TEXT,ts REAL);
CREATE TABLE IF NOT EXISTS tasks(id INTEGER PRIMARY KEY,title TEXT,done INTEGER DEFAULT 0,ts REAL);""")
    c.commit()
    c.close()


def add_row(t, d):
    cols = TABLES[t]
    q(f"INSERT INTO {t}({','.join(cols)},ts) VALUES({','.join('?' * len(cols))},?)", [str(d.get(k, ""))[:4000] for k in cols] + [time.time()])
    if t == "chats":
        q("DELETE FROM chats WHERE id NOT IN (SELECT id FROM chats ORDER BY id DESC LIMIT 500)")


def P(p):
    p = os.path.abspath(os.path.expanduser(p or "~"))
    c = load_cfg()
    if c.get("restrict_to_root"):
        r = os.path.abspath(os.path.expanduser(c.get("root_dir", "~")))
        if os.path.commonpath([p, r]) != r:
            raise PermissionError("path is outside root_dir")
    return p


def opener(target, url=False):
    for exe in ("termux-open-url" if url else "termux-open", "xdg-open"):
        if shutil.which(exe):
            subprocess.Popen([exe, target], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            return True
    return False


def strip(s):
    return html.unescape(re.sub(r"<[^>]+>", "", s)).strip()


def t_list_files(a):
    p = P(a.get("path"))
    items = []
    for n in sorted(os.listdir(p))[:100]:
        f = os.path.join(p, n)
        items.append({"name": n, "dir": os.path.isdir(f), "size": os.path.getsize(f) if os.path.isfile(f) else None})
    return {"path": p, "items": items}


def t_read_file(a):
    p = P(a["path"])
    with open(p, encoding="utf-8", errors="replace") as f:
        s = f.read(20001)
    return {"path": p, "content": s[:20000], "truncated": len(s) > 20000}


def t_write_file(a):
    p = P(a["path"])
    os.makedirs(os.path.dirname(p), exist_ok=True)
    with open(p, "a" if a.get("append") else "w", encoding="utf-8") as f:
        f.write(a.get("content", ""))
    return {"written": p}


def t_create_file(a):
    p = P(a["path"])
    if os.path.exists(p):
        raise FileExistsError("already exists: " + p)
    return t_write_file(a)


def t_create_folder(a):
    p = P(a["path"])
    os.makedirs(p, exist_ok=True)
    return {"created": p}


def t_rename_path(a):
    s, d = P(a["path"]), P(a["new_path"])
    os.rename(s, d)
    return {"renamed": s, "to": d}


def t_delete_path(a):
    p = P(a["path"])
    shutil.rmtree(p) if os.path.isdir(p) else os.remove(p)
    return {"deleted": p}


def t_open_path(a):
    t = a["path"]
    url = t.startswith(("http://", "https://"))
    ok = opener(t if url else P(t), url)
    return {"opened": ok, "target": t, **({} if ok else {"note": "install termux-api (pkg install termux-api)"})}


def t_open_folder(a):
    r = t_list_files(a)
    r["opened"] = opener(r["path"])
    return r


def t_web_search(a):
    req = urllib.request.Request("https://html.duckduckgo.com/html/?q=" + urllib.parse.quote(a["query"]), headers={"User-Agent": "Mozilla/5.0"})
    h = urllib.request.urlopen(req, timeout=10).read().decode("utf-8", "replace")
    out = []
    for m in re.finditer(r'class="result__a"[^>]*href="([^"]+)"[^>]*>(.*?)</a>.*?class="result__snippet"[^>]*>(.*?)</a>', h, re.S):
        u = m.group(1)
        mm = re.search(r"uddg=([^&]+)", u)
        out.append({"title": strip(m.group(2)), "url": urllib.parse.unquote(mm.group(1)) if mm else u, "snippet": strip(m.group(3))})
        if len(out) >= 5:
            break
    return {"results": out}


def t_system_info(a):
    mem = {}
    try:
        for l in open("/proc/meminfo"):
            k, v = l.split(":")
            mem[k] = int(v.split()[0]) // 1024
    except Exception:
        pass
    d = shutil.disk_usage(os.path.expanduser("~"))
    i = {"os": platform.platform(), "python": platform.python_version(), "cpu_cores": os.cpu_count(),
         "ram_total_mb": mem.get("MemTotal"), "ram_free_mb": mem.get("MemAvailable"),
         "disk_free_gb": round(d.free / 2**30, 1), "disk_total_gb": round(d.total / 2**30, 1),
         "time": time.strftime("%Y-%m-%d %H:%M:%S")}
    try:
        i["load"] = os.getloadavg()
    except Exception:
        pass
    if shutil.which("termux-battery-status"):
        try:
            i["battery"] = json.loads(subprocess.run(["termux-battery-status"], capture_output=True, text=True, timeout=4).stdout)
        except Exception:
            pass
    return i


def t_run_command(a):
    r = subprocess.run(a["command"], shell=True, capture_output=True, text=True, timeout=20, cwd=P(a.get("cwd") or load_cfg().get("root_dir", "~")))
    return {"exit": r.returncode, "stdout": r.stdout[-3000:], "stderr": r.stderr[-1500:]}


def t_save_memory(a):
    q("DELETE FROM memory WHERE key=?", (a["key"],))
    add_row("memory", a)
    return {"saved": a["key"]}


def t_recall_memory(a):
    s = "%" + a.get("query", "") + "%"
    rows, _ = q("SELECT key,value FROM memory WHERE key LIKE ? OR value LIKE ? ORDER BY id DESC LIMIT 20", (s, s))
    return {"memories": rows}


def t_brain_learn(a):
    add_row("brain", a)
    return {"learned": a["topic"]}


def t_brain_search(a):
    s = "%" + a.get("query", "") + "%"
    rows, _ = q("SELECT topic,content FROM brain WHERE topic LIKE ? OR content LIKE ? ORDER BY id DESC LIMIT 10", (s, s))
    return {"results": rows}


def t_add_task(a):
    add_row("tasks", a)
    return {"added": a["title"]}


def t_list_tasks(a):
    rows, _ = q("SELECT id,title,done FROM tasks ORDER BY done,id DESC LIMIT 50")
    return {"tasks": rows}


def t_complete_task(a):
    q("UPDATE tasks SET done=1 WHERE id=?", (int(a["id"]),))
    return {"completed": a["id"]}


TOOLS = {k[2:]: v for k, v in globals().items() if k.startswith("t_")}


class H(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, *a):
        pass

    def out(self, obj, code=200, ctype="application/json", raw=None):
        b = raw if raw is not None else json.dumps(obj, ensure_ascii=False).encode()
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(b)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(b)

    def body(self):
        n = int(self.headers.get("Content-Length") or 0)
        return json.loads(self.rfile.read(n) or b"{}") if n else {}

    def route(self, m):
        p = self.path.split("?")[0].strip("/").split("/")
        try:
            if m == "GET" and p == [""]:
                return self.out(None, ctype="text/html; charset=utf-8", raw=open(PAGE, "rb").read())
            if p == ["api", "config"]:
                if m == "POST":
                    c = load_cfg(); c.update(self.body()); save_cfg(c)
                return self.out(load_cfg())
            if p == ["api", "tool"] and m == "POST":
                d = self.body()
                try:
                    return self.out({"ok": True, "result": TOOLS[d["name"]](d.get("args") or {})})
                except Exception as e:
                    return self.out({"ok": False, "error": f"{type(e).__name__}: {e}"})
            if p[:2] == ["api", "db"] and len(p) >= 3 and p[2] in TABLES:
                t = p[2]
                if m == "GET":
                    return self.out(q(f"SELECT * FROM {t} ORDER BY id LIMIT 300")[0])
                if m == "POST" and len(p) == 3:
                    add_row(t, self.body()); return self.out({"ok": True})
                if m == "POST" and len(p) == 5 and p[4] == "toggle":
                    q("UPDATE tasks SET done=1-done WHERE id=?", (int(p[3]),)); return self.out({"ok": True})
                if m == "DELETE":
                    q(f"DELETE FROM {t} WHERE id=?", (int(p[3]),)) if len(p) > 3 else q(f"DELETE FROM {t}")
                    return self.out({"ok": True})
            self.out({"error": "not found"}, 404)
        except Exception as e:
            self.out({"error": str(e)}, 500)

    do_GET = lambda s: s.route("GET")
    do_POST = lambda s: s.route("POST")
    do_DELETE = lambda s: s.route("DELETE")


if __name__ == "__main__":
    init_db()
    c = load_cfg()
    host, port = c.get("host", "127.0.0.1"), int(c.get("port", 8765))
    print(f"NOVA running -> http://localhost:{port}   (Ctrl+C to stop)")
    try:
        ThreadingHTTPServer((host, port), H).serve_forever()
    except KeyboardInterrupt:
        sys.exit(0)
