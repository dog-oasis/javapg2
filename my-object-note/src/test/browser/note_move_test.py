"""Browser/CDP helpers and historical manual-save scenarios.
The command below runs the current autosave-aware regression suite.
Run from my-object-note: python src/test/browser/note_move_test.py
Only a temporary copy of the application and synthetic data are used.
"""
import base64
from contextlib import closing
import json
import os
from pathlib import Path
import shutil
import socket
import sqlite3
import struct
import subprocess
import tempfile
import time
import urllib.request


class DevTools:
    """Small local WebSocket client for Chrome DevTools Protocol."""
    def __init__(self, url):
        from urllib.parse import urlsplit
        address = urlsplit(url)
        self.socket = socket.create_connection((address.hostname, address.port), timeout=10)
        key = base64.b64encode(os.urandom(16)).decode()
        request = (f"GET {address.path} HTTP/1.1\r\nHost: {address.netloc}\r\n"
                   f"Upgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: {key}\r\n"
                   "Sec-WebSocket-Version: 13\r\n\r\n")
        self.socket.sendall(request.encode())
        self.input = self.socket.makefile("rb")
        assert b"101" in self.input.readline(), "WebSocket handshake failed"
        while self.input.readline() != b"\r\n":
            pass
        self.sequence = 0
        self.events = []

    def send(self, request_id, method, params=None):
        payload = json.dumps({"id": request_id, "method": method, "params": params or {}}).encode()
        mask = os.urandom(4)
        size = len(payload)
        header = bytes([0x81, 0x80 | size]) if size < 126 else (bytes([0x81, 0xfe]) + struct.pack("!H", size) if size < 65536 else bytes([0x81, 0xff]) + struct.pack("!Q", size))
        self.socket.sendall(header + mask + bytes(value ^ mask[i % 4] for i, value in enumerate(payload)))

    def call(self, method, params=None):
        self.sequence += 1
        request_id = self.sequence
        self.send(request_id, method, params)
        while True:
            first, second = self.input.read(2)
            length = second & 127
            if length == 126:
                length = struct.unpack("!H", self.input.read(2))[0]
            elif length == 127:
                length = struct.unpack("!Q", self.input.read(8))[0]
            response = json.loads(self.input.read(length))
            if "method" in response:
                self.events.append(response)
                if response["method"] == "Page.javascriptDialogOpening" and response["params"]["type"] == "beforeunload":
                    self.send(0, "Page.handleJavaScriptDialog", {"accept": True})
            if response.get("id") == request_id:
                assert "error" not in response, response
                return response.get("result", {})

    def js(self, expression):
        result = self.call("Runtime.evaluate", {"expression": expression, "returnByValue": True, "awaitPromise": True})
        assert "exceptionDetails" not in result, result
        return result.get("result", {}).get("value")

    def wait(self, expression):
        deadline = time.monotonic() + 15
        while time.monotonic() < deadline:
            if self.js(expression):
                return
            time.sleep(.05)
        raise AssertionError("Timeout: " + expression)

    def close(self):
        self.input.close()
        self.socket.close()

    def reload(self):
        self.js('window.__reloadPending = true')
        self.call('Page.reload')
        self.wait("!window.__reloadPending && document.readyState==='complete'")


def port():
    with socket.socket() as probe:
        probe.bind(("127.0.0.1", 0))
        return probe.getsockname()[1]


def drag_page(client, source, target, position, allowed=True, note=False, block=False):
    """Drag using browser mouse input, including the native HTML drag events."""
    client.events.clear()
    client.call("Input.setInterceptDrags", {"enabled": True})
    start_selector = ('[data-note-id="' + source + '"] .note-drag-handle') if note else ('[data-page-id="' + source + '"] .tree-page-name')
    if block:
        start_selector = '[data-block-id="' + source + '"] .block-drag-handle'
    start = client.js("(()=>{const r=document.querySelector(" + json.dumps(start_selector) + ").getBoundingClientRect();return {x:r.left+r.width/2,y:r.top+r.height/2}})()")
    target_selector = target if target.startswith("#") else ('[data-block-id="' if block else '[data-note-id="' if note else '[data-page-id="') + target + '"]'
    end = client.js("(()=>{const r=document.querySelector(" + json.dumps(target_selector) + ").getBoundingClientRect();return {x:r.left+65,y:" + ("r.top+3" if position == "before" else "r.bottom-3") + "}})()")
    client.call("Input.dispatchMouseEvent", {"type": "mouseMoved", **start})
    client.call("Input.dispatchMouseEvent", {"type": "mousePressed", "button": "left", "buttons": 1, "clickCount": 1, **start})
    for step in range(1, 9):
        point = {key: start[key] + (end[key] - start[key]) * step / 8 for key in ["x", "y"]}
        client.call("Input.dispatchMouseEvent", {"type": "mouseMoved", "button": "left", "buttons": 1, **point})
        time.sleep(.05)
    intercepted = next((event for event in client.events if event.get("method") == "Input.dragIntercepted"), None)
    assert intercepted, "browser did not begin a native drag"
    drag_data = intercepted["params"]["data"]
    # ヘッドレス環境ではOSのドロップ操作をCDPで明示して完了させる。
    for kind in ["dragEnter", "dragOver"]:
        client.call("Input.dispatchDragEvent", {"type": kind, "data": drag_data, **end})
    hint_class = ('block-drop-' if block else 'drop-') + position
    hint = client.js("document.querySelector(" + json.dumps(target_selector) + ").classList.contains(" + json.dumps(hint_class) + ")")
    if (note or block) and allowed:
        pseudo = '::before' if position == 'before' else '::after'
        assert client.js("getComputedStyle(document.querySelector(" + json.dumps(target_selector) + ")," + json.dumps(pseudo) + ").backgroundColor") == 'rgb(99, 139, 96)'
    client.call("Input.dispatchDragEvent", {"type": "drop", "data": drag_data, **end})
    client.call("Input.dispatchMouseEvent", {"type": "mouseReleased", "button": "left", "buttons": 0, "clickCount": 1, **end})
    client.call("Input.setInterceptDrags", {"enabled": False})
    assert hint == allowed, "incorrect drop hint / cross-level rejection"
    client.wait("draggedBlockId === null" if block else "!noteOrderSaving && draggedNote === null" if note else "!pageSaving && draggedPageId === null")


def stop(process):
    if process is None or process.poll() is not None:
        return
    if os.name == "nt":
        subprocess.run(["taskkill", "/PID", str(process.pid), "/T", "/F"],
                       stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
                       creationflags=subprocess.CREATE_NO_WINDOW)
    else:
        import signal
        os.killpg(process.pid, signal.SIGTERM)
    process.wait(timeout=10)


def main():
    root = Path(__file__).resolve().parents[3]
    candidates = [shutil.which("msedge"), shutil.which("google-chrome"), shutil.which("chromium"),
                  r"C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe",
                  r"C:\Program Files\Google\Chrome\Application\chrome.exe",
                  "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"]
    browser = next((p for p in candidates if p and Path(p).is_file()), None)
    if not browser:
        raise SystemExit("SKIP: installed Edge/Chrome not found")
    flags = {"creationflags": subprocess.CREATE_NO_WINDOW} if os.name == "nt" else {"start_new_session": True}
    with tempfile.TemporaryDirectory(prefix="note-move-browser-") as temporary:
        folder = Path(temporary)
        project = folder / "project with spaces"
        project.mkdir()
        shutil.copytree(root / "src/main", project / "src/main")
        shutil.copytree(root / "lib", project / "lib")
        for script in ["run.bat", "run.sh"]:
            shutil.copy2(root / script, project / script)
        data = project / "data"
        data.mkdir()
        encode = lambda value: base64.b64encode(value.encode()).decode()
        rows = [["P", "source", "", "Source"], ["P", "dest", "", "Destination"],
                ["P", "child", "dest", "Child"], ["P", "deep", "child", "Grandchild"],
                ["P", "second", "dest", "Second"], ["P", "third", "dest", "Third"],
                ["N", "note", "source", "Original", "Body", "Memo", "Reflection", "100"]]
        text = "\n".join("\t".join([row[0]] + [encode(v) for v in row[1:-1]] +
                                  ([row[-1]] if row[0] == "N" else [encode(row[-1])])) for row in rows)
        (data / "notebook.tsv").write_text(text, encoding="utf-8")
        http_port = port()
        command = ["cmd.exe", "/d", "/c", "run.bat", str(http_port)] if os.name == "nt" else ["sh", "run.sh", str(http_port)]
        server = chrome = client = None
        with (folder / "server.log").open("wb") as log:
            try:
                server = subprocess.Popen(command, cwd=project, stdout=log, stderr=log, **flags)
                url = f"http://127.0.0.1:{http_port}"
                deadline = time.monotonic() + 60
                while True:
                    try:
                        with urllib.request.urlopen(url + "/api/bootstrap", timeout=1) as response:
                            assert response.status == 200
                        break
                    except OSError:
                        if time.monotonic() > deadline or server.poll() is not None:
                            raise AssertionError("Server startup failed")
                        time.sleep(.1)
                profile = folder / "browser-profile"
                chrome = subprocess.Popen([browser, "--headless=new", "--no-first-run", "--disable-background-networking",
                                           "--disable-component-update", "--disable-sync", "--remote-debugging-port=0",
                                           f"--user-data-dir={profile}", "about:blank"],
                                          stdout=subprocess.DEVNULL, stderr=log, **flags)
                deadline = time.monotonic() + 30
                while not (profile / "DevToolsActivePort").exists():
                    assert time.monotonic() < deadline and chrome.poll() is None, "Browser startup failed"
                    time.sleep(.1)
                debug_port = (profile / "DevToolsActivePort").read_text().splitlines()[0]
                with urllib.request.urlopen(f"http://127.0.0.1:{debug_port}/json") as response:
                    target = next(t for t in json.load(response) if t["type"] == "page")
                client = DevTools(target["webSocketDebuggerUrl"])
                client.call('Page.enable')
                client.call("Emulation.setDeviceMetricsOverride", {"width": 1200, "height": 900, "deviceScaleFactor": 1, "mobile": False})
                client.call("Page.navigate", {"url": url})
                client.wait("typeof state !== 'undefined' && state.notes.length === 1")
                client.js("openPage('source'); selectNote('note')")
                assert client.js("!$('#move-note-button').classList.contains('hidden')")
                contents = {"title": "Unsaved title", "body": "Unsaved body\n日本語 🐦", "memo": "Unsaved memo", "reflection": "Unsaved reflection"}
                fill = "Object.entries(" + json.dumps(contents) + ").forEach(([key,value])=>$('#note-'+key).value=value)"
                client.js(fill + "; $('#move-note-button').click()")
                assert client.js("moveNoteDialog.open && [...$('#move-note-page').options].some(o=>o.value==='deep' && o.textContent==='Destination / Child / Grandchild')")
                assert client.js("[...$('#move-note-page').options].find(o=>o.value==='source').disabled")
                client.js("$('#cancel-move-note').click()")
                assert client.js("!moveNoteDialog.open && $('#note-title').value==='Unsaved title' && state.activePageId==='source'")
                print("PASS browser: menu, child/grandchild choices, current page disabled, cancel retains draft")
                client.js("$('#move-note-button').click()")
                client.call("Input.dispatchKeyEvent", {"type": "keyDown", "key": "Escape", "code": "Escape", "windowsVirtualKeyCode": 27})
                client.call("Input.dispatchKeyEvent", {"type": "keyUp", "key": "Escape", "code": "Escape", "windowsVirtualKeyCode": 27})
                client.wait("!moveNoteDialog.open")
                assert client.js("!moveNoteDialog.open && $('#note-title').value==='Unsaved title'")
                database = data / "notebook.db"
                with closing(sqlite3.connect(database)) as connection, connection:
                    before = connection.execute("SELECT * FROM notes").fetchall()
                    connection.execute("CREATE TRIGGER fail_move BEFORE UPDATE ON app_meta WHEN NEW.key='revision' BEGIN SELECT RAISE(ABORT,'test'); END")
                client.js("$('#move-note-button').click(); $('#move-note-page').value='deep'; $('#move-note-form').requestSubmit()")
                client.wait("!noteSaving && !$('#move-note-error').classList.contains('hidden')")
                assert client.js("moveNoteDialog.open && state.activePageId==='source' && state.notes[0].pageId==='source'")
                assert client.js("JSON.stringify(Object.fromEntries(Object.entries(editorValues('source')).filter(([key])=>!key.startsWith('block') && !key.startsWith('deletedBlock'))))") == json.dumps({"pageId": "source", **contents}, ensure_ascii=False, separators=(",", ":"))
                with closing(sqlite3.connect(database)) as connection, connection:
                    assert connection.execute("SELECT * FROM notes").fetchall() == before
                    connection.execute("DROP TRIGGER fail_move")
                print("PASS browser: failed move keeps editor, membership, database; error shown in dialog")
                client.js("window.originalFetch=window.fetch; window.fetch=async (...args)=>{await new Promise(resolve=>window.resumeMove=resolve); return originalFetch(...args)}; $('#move-note-form').requestSubmit()")
                assert client.js("noteSaving && $('#confirm-move-note').disabled && $('#cancel-move-note').disabled")
                client.call("Input.dispatchKeyEvent", {"type": "keyDown", "key": "Escape", "code": "Escape", "windowsVirtualKeyCode": 27})
                client.call("Input.dispatchKeyEvent", {"type": "keyUp", "key": "Escape", "code": "Escape", "windowsVirtualKeyCode": 27})
                assert client.js("moveNoteDialog.open")
                client.js("$('#move-note-form').requestSubmit(); window.fetch=window.originalFetch; window.resumeMove()")
                client.wait("!noteSaving && !moveNoteDialog.open")
                assert client.js("state.activePageId==='deep' && state.activeNoteId==='note' && state.notes.length===1 && state.expanded.has('dest') && state.expanded.has('child')")
                with closing(sqlite3.connect(database)) as connection, connection:
                    saved = connection.execute("SELECT id,page_id,title,body,memo,reflection FROM notes").fetchall()
                    assert saved == [("note", "deep", contents["title"], contents["body"], contents["memo"], contents["reflection"])]
                print("PASS browser: retry saves unsaved fields and page_id once, prevents duplicate submit, opens destination")
                client.reload()
                client.wait("typeof state !== 'undefined' && state.notes.length===1 && state.notes[0].pageId==='deep'")
                client.js("openPage('deep'); selectNote('note')")
                assert client.js("Boolean($('#note-body'))"), client.js("({state,editorBlocks,noteSaving,editorKey,html:$('#block-list').innerHTML})")
                assert client.js("$('#note-body').value") == contents["body"]
                client.js("startNewNote()")
                assert client.js("$('#move-note-button').classList.contains('hidden')")
                print("PASS browser: reload preserves move and contents; new unsaved note has no move action")
                client.js("openPage('deep'); selectNote('note'); $('#note-body').value='Still editing after drag'; state.expanded.add('dest'); state.expanded.add('child'); renderTree()")
                client.js("window.dragTrace=[]; ['dragstart','dragover','drop','dragend'].forEach(type=>document.addEventListener(type,e=>dragTrace.push({type,target:e.target.closest('.tree-row')?.dataset.pageId,drop:e.dataTransfer?.dropEffect})))")
                with closing(sqlite3.connect(database)) as connection:
                    original_notes = connection.execute("SELECT * FROM notes").fetchall()
                    original_parents = connection.execute("SELECT id,parent_id FROM pages ORDER BY id").fetchall()
                drag_page(client, "source", "dest", "after")
                assert client.js("JSON.stringify(childPages(null).map(p=>p.id))") == '["dest","source"]', client.js("({pages:state.pages,toast:$('#toast').textContent,events:dragTrace.slice(-12)})")
                assert client.js("$('#note-body').value==='Still editing after drag' && state.activeNoteId==='note'")
                assert client.js("document.querySelector('[data-page-id=\"dest\"]').parentElement.querySelector('[data-page-id=\"deep\"]') !== null")
                drag_page(client, "third", "child", "before")
                assert client.js("JSON.stringify(childPages('dest').map(p=>p.id))") == '["third","child","second"]'
                drag_page(client, "third", "second", "after")
                assert client.js("JSON.stringify(childPages('dest').map(p=>p.id))") == '["child","second","third"]'
                order_before_invalid = client.js("JSON.stringify(state.pages)")
                drag_page(client, "child", "source", "before", allowed=False)
                assert client.js("JSON.stringify(state.pages)") == order_before_invalid
                drag_page(client, "source", "#note-body", "before", allowed=False)
                assert client.js("$('#note-body').value==='Still editing after drag'")
                print("PASS browser: native root/child drag up/down, drop hints, subtree, cross-level rejection, unsaved editor retained")
                with closing(sqlite3.connect(database)) as connection, connection:
                    before_order = connection.execute("SELECT * FROM pages ORDER BY list_order").fetchall()
                    connection.execute("CREATE TRIGGER fail_order BEFORE UPDATE ON app_meta WHEN NEW.key='revision' BEGIN SELECT RAISE(ABORT,'test'); END")
                drag_page(client, "source", "dest", "before")
                assert client.js("JSON.stringify(state.pages)") == order_before_invalid
                with closing(sqlite3.connect(database)) as connection, connection:
                    assert connection.execute("SELECT * FROM pages ORDER BY list_order").fetchall() == before_order
                    connection.execute("DROP TRIGGER fail_order")
                assert client.js("$('#note-body').value==='Still editing after drag'")
                drag_page(client, "source", "dest", "before")
                assert client.js("JSON.stringify(childPages(null).map(p=>p.id))") == '["source","dest"]'
                # 最後は変更後の順序で再読み込みし、DBの親子関係とノートも比較する。
                drag_page(client, "source", "dest", "after")
                client.reload()
                client.wait("typeof state !== 'undefined' && state.pages.length===6")
                assert client.js("JSON.stringify(childPages(null).map(p=>p.id))") == '["dest","source"]'
                with closing(sqlite3.connect(database)) as connection:
                    assert connection.execute("SELECT id,parent_id FROM pages ORDER BY id").fetchall() == original_parents
                    assert connection.execute("SELECT * FROM notes").fetchall() == original_notes
                print("PASS browser: failed order rolls back DOM/DB, retry and reload persist, notes and parents unchanged")
                ids = client.js("(async()=>{const ids=[]; for(const title of ['Second','Third']) {const n=await api('/api/notes',{pageId:'deep',title,body:'Saved body',memo:'Saved memo',reflection:'Saved reflection'});state.notes.push(n);ids.push(n.id)} openPage('deep');selectNote('note');return ids})()")
                second, third = ids
                client.js(fill)
                editor_before = client.js("JSON.stringify(editorValues('deep'))")
                order = lambda: client.js("notesForPage('deep').map(n=>n.id)")
                with closing(sqlite3.connect(database)) as connection:
                    saved_contents = connection.execute("SELECT id,page_id,title,body,memo,reflection,updated_at FROM notes ORDER BY id").fetchall()
                client.js("renderHome()")
                recent_before = client.js("$('#recent-notes').textContent")
                drag_page(client, third, 'note', 'before', note=True)
                assert order() == [third, 'note', second]
                assert client.js("JSON.stringify(editorValues('deep'))") == editor_before
                assert client.js("state.activeNoteId") == 'note'
                drag_page(client, third, second, 'after', note=True)
                assert order() == ['note', second, third]
                drag_page(client, 'note', '#note-body', 'before', allowed=False, note=True)
                assert client.js("JSON.stringify(editorValues('deep'))") == editor_before
                with closing(sqlite3.connect(database)) as connection, connection:
                    before_notes = connection.execute("SELECT * FROM notes ORDER BY list_order").fetchall()
                    connection.execute("CREATE TRIGGER fail_note_order BEFORE UPDATE ON app_meta WHEN NEW.key='revision' BEGIN SELECT RAISE(ABORT,'test'); END")
                drag_page(client, third, 'note', 'before', note=True)
                assert order() == ['note', second, third]
                assert client.js("JSON.stringify(editorValues('deep'))") == editor_before
                with closing(sqlite3.connect(database)) as connection, connection:
                    assert connection.execute("SELECT * FROM notes ORDER BY list_order").fetchall() == before_notes
                    connection.execute("DROP TRIGGER fail_note_order")
                drag_page(client, third, 'note', 'before', note=True)
                client.js("renderHome()")
                assert client.js("$('#recent-notes').textContent") == recent_before
                assert client.js("JSON.stringify(editorValues('deep'))") == editor_before
                # 新規ノートの未保存文章も並び替えで失わない。
                client.js("startNewNote(); $('#note-body').value='Unsaved new draft'")
                drag_page(client, second, third, 'before', note=True)
                assert order() == [second, third, 'note']
                assert client.js("state.activeNoteId==='draft' && $('#note-body').value==='Unsaved new draft'")
                with closing(sqlite3.connect(database)) as connection:
                    assert connection.execute("SELECT id,page_id,title,body,memo,reflection,updated_at FROM notes ORDER BY id").fetchall() == saved_contents
                print("PASS browser: native note handle drag up/down, green hints, editor/draft retained, recent unchanged, SQL failure rollback and retry")
                stop(server)
                server = subprocess.Popen(command, cwd=project, stdout=log, stderr=log, **flags)
                deadline = time.monotonic() + 60
                while True:
                    try:
                        with urllib.request.urlopen(url + '/api/bootstrap', timeout=1):
                            break
                    except OSError:
                        assert time.monotonic() < deadline and server.poll() is None, 'Restart failed'
                        time.sleep(.1)
                client.reload()
                client.wait("typeof state !== 'undefined' && state.notes.length===3")
                client.js("openPage('deep')")
                assert order() == [second, third, 'note']
                last = client.js("(async()=>{const n=await api('/api/notes',{pageId:'deep',title:'Last'});state.notes.push(n);renderPage();return n.id})()")
                assert order() == [second, third, 'note', last]
                print("PASS browser: actual server restart preserves note order; new note appends last")
                from block_checks import check_blocks
                saved_blocks = check_blocks(client, folder, database, url, drag_page)
                stop(server)
                server = subprocess.Popen(command, cwd=project, stdout=log, stderr=log, **flags)
                deadline = time.monotonic() + 60
                while True:
                    try:
                        with urllib.request.urlopen(url + '/api/bootstrap', timeout=1):
                            break
                    except OSError:
                        assert time.monotonic() < deadline and server.poll() is None, 'Restart failed'
                        time.sleep(.1)
                client.reload()
                client.wait("typeof state !== 'undefined' && state.notes.length===4")
                client.js("openPage('deep'); selectNote('note')")
                assert client.js("JSON.stringify(editorBlocks)") == saved_blocks
                client.wait("[...document.querySelectorAll('.block-image-button img')].every(img=>img.complete && img.naturalWidth>0)")
                print('PASS browser: real server restart preserves block headings, text, URL, image bytes and block order')
                from trash_checks import check_trash
                expected_trash = check_trash(client, database)
                stop(server)
                server = subprocess.Popen(command, cwd=project, stdout=log, stderr=log, **flags)
                deadline = time.monotonic() + 60
                while True:
                    try:
                        with urllib.request.urlopen(url + '/api/bootstrap', timeout=1):
                            break
                    except OSError:
                        assert time.monotonic() < deadline and server.poll() is None, 'Restart failed'
                        time.sleep(.1)
                client.reload()
                client.wait("typeof state!=='undefined' && state.notes.length===" + str(expected_trash['noteCount']))
                client.js("$('#trash-button').click()")
                client.wait('trashLoaded')
                assert client.js('trashEntries.map(e=>e.id)') == expected_trash['ids']
                print('PASS browser trash: real restart preserves trash entries, remaining days and capacity')
                from block_trash_checks import check_block_trash
                def restart_for_block_trash():
                    nonlocal server
                    stop(server)
                    server = subprocess.Popen(command, cwd=project, stdout=log, stderr=log, **flags)
                    deadline = time.monotonic() + 60
                    while True:
                        try:
                            with urllib.request.urlopen(url + '/api/bootstrap', timeout=1):
                                break
                        except OSError:
                            assert time.monotonic() < deadline and server.poll() is None, 'Individual trash restart failed'
                            time.sleep(.1)
                check_block_trash(client, database, restart_for_block_trash)
                from usability_checks import check_usability
                check_usability(client, folder, database, url, restart_for_block_trash, drag_page)
                from document_checks import check_documents
                check_documents(client, folder, database, url, restart_for_block_trash, drag_page)
            finally:
                if client:
                    client.close()
                stop(chrome)
                stop(server)


if __name__ == "__main__":
    from autosave_test import main as autosave_main
    autosave_main()
