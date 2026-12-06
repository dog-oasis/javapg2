"""Autosave-aware browser regression suite. Only temporary synthetic data is used."""
import base64
from contextlib import closing
import json
import os
from pathlib import Path
import shutil
import sqlite3
import subprocess
import tempfile
import time
import urllib.request
from note_move_test import DevTools, port, stop, drag_page
from document_checks import sample_pdf


def check_autosave(client, folder, database, restart, url):
    def js(expression):
        return client.js(expression)

    def edit(value, selector='#note-body'):
        js("(()=>{const input=document.querySelector(" + json.dumps(selector) + ");input.value=" + json.dumps(value) + ";input.dispatchEvent(new Event('input',{bubbles:true}))})()")

    def saved():
        client.wait("!autoSaveInFlight && !editorIsDirty() && $('#save-state').textContent==='✓ 保存済み'")

    def body(id='note'):
        with closing(sqlite3.connect(database)) as connection:
            return connection.execute('SELECT body FROM notes WHERE id=?', [id]).fetchone()[0]

    def sql(statement):
        with closing(sqlite3.connect(database)) as connection, connection:
            connection.execute(statement)

    def fail_saves():
        sql("CREATE TRIGGER fail_autosave BEFORE UPDATE ON app_meta WHEN NEW.key='revision' BEGIN SELECT RAISE(ABORT,'test'); END")

    js("openPage('source');selectNote('note')")
    saved()
    for value in ['連続入力1', '連続入力12', '連続入力123', '連続入力1234']:
        edit(value); time.sleep(.3)
        assert body() == 'Body'
    last_edit = js('Date.now()')
    assert js("$('#save-state').textContent") == '編集中'
    saved()
    assert body() == '連続入力1234' and 900 <= js('Date.now()') - last_edit < 9000
    assert js("$('#last-saved').textContent.includes('最終保存：')")
    # A paused Japanese conversion must not be committed before compositionend.
    js("$('#note-body').dispatchEvent(new CompositionEvent('compositionstart',{bubbles:true}))")
    edit('日本語の変換中')
    time.sleep(1.8)
    assert body() == '連続入力1234'
    js("$('#note-body').dispatchEvent(new CompositionEvent('compositionend',{bubbles:true}))")
    saved(); assert body() == '日本語の変換中'
    print('PASS autosave: 1.5-second debounce after continuous input, composition pause, saved state and timestamp')

    # Hold a committed response while editing; a second request must not overtake it.
    js("""window.realAutoFetch=window.fetch;window.saveStats={active:0,max:0,bodies:[],hold:1};
    window.fetch=async(input,options)=>{
      if(String(input)==='/api/notes/update'){
        saveStats.active++;saveStats.max=Math.max(saveStats.max,saveStats.active);
        saveStats.bodies.push(new URLSearchParams(options.body).get('body'));
        try {const response=await realAutoFetch(input,options);if(saveStats.hold-- > 0)await new Promise(resolve=>window.releaseSave=resolve);return response;}
        finally {saveStats.active--;}
      }return realAutoFetch(input,options);
    }""")
    edit('通信中の最初の文章')
    client.wait("typeof releaseSave==='function' && !!autoSaveInFlight")
    assert js("$('#save-state').textContent==='保存中…' && !$('#note-body').disabled")
    edit('通信中に追加した最新の文章 🐦')
    js("$('#note-form').requestSubmit();void openPage('child');void openPage('dest');true")
    assert js("state.activePageId==='source' && $('#note-body').value==='通信中に追加した最新の文章 🐦'")
    js('releaseSave()')
    client.wait("!navigationPromise && state.activePageId==='dest' && !autoSaveInFlight")
    assert body() == '通信中に追加した最新の文章 🐦'
    assert js('saveStats.max') == 1
    assert js('saveStats.bodies') == ['通信中の最初の文章', '通信中に追加した最新の文章 🐦']
    js('window.fetch=realAutoFetch;delete window.releaseSave;openPage(\'source\');selectNote(\'note\')')
    assert js("$('#note-body').value") == body()
    print('PASS autosave: editing during a delayed save, serialized manual/automatic requests, latest navigation target and newest content protected')

    last_time = js("$('#last-saved').textContent")
    fail_saves(); edit('失敗しても残る文章')
    client.wait("!autoSaveInFlight && $('#save-state').textContent==='保存できませんでした'")
    assert js("$('#note-body').value==='失敗しても残る文章' && !$('#save-error').classList.contains('hidden')")
    assert js("$('#last-saved').textContent") == last_time
    assert body() == '通信中に追加した最新の文章 🐦'
    js("void openPage('dest');true")
    client.wait('!navigationPromise && !autoSaveInFlight')
    assert js("state.activePageId==='source' && $('#note-body').value==='失敗しても残る文章'")
    # Unsaved unload warnings are tested with a cancelable beforeunload event.
    assert js("(()=>{const e=new Event('beforeunload',{cancelable:true});window.dispatchEvent(e);return e.defaultPrevented})()")
    sql('DROP TRIGGER fail_autosave')
    js("$('#note-form').requestSubmit()")
    saved(); assert body() == '失敗しても残る文章'
    assert js("(()=>{const e=new Event('beforeunload',{cancelable:true});window.dispatchEvent(e);return !e.defaultPrevented})()")
    print('PASS autosave: SQL failure keeps input/DB/timestamp, navigation blocked, retry succeeds, unsaved-only close warning')

    # New note: commit succeeds but both the POST response and recovery GET are lost.
    js("startNewNote();window.createRequests=[];window.loseCreate=true;window.loseRecovery=false;window.fetch=async(input,options)=>{if(String(input)==='/api/notes'){createRequests.push(new URLSearchParams(options.body).get('clientNoteId'));const response=await realAutoFetch(input,options);if(loseCreate){loseCreate=false;loseRecovery=true;throw new TypeError('lost response')}return response;}if(String(input)==='/api/bootstrap'&&loseRecovery){loseRecovery=false;throw new TypeError('offline')}return realAutoFetch(input,options)}")
    edit('新規ノート', '#note-title'); edit('初回保存の文章')
    client.wait("!autoSaveInFlight && $('#save-state').textContent==='保存できませんでした'")
    assert js("state.activeNoteId==='draft'")
    edit('初回応答がなくても最新の文章')
    js("$('#note-form').requestSubmit()")
    saved()
    new_id = js('state.activeNoteId')
    assert js('createRequests.length===2 && createRequests[0]===createRequests[1]')
    assert body(new_id) == '初回応答がなくても最新の文章'
    with closing(sqlite3.connect(database)) as connection:
        assert connection.execute('SELECT COUNT(*) FROM notes WHERE title=?', ['新規ノート']).fetchone()[0] == 1
    js('window.fetch=realAutoFetch')
    # The same lost-response recovery applies to an update with further typing.
    js("window.loseUpdate=true;window.loseRecovery=false;window.fetch=async(input,options)=>{if(String(input)==='/api/notes/update'&&loseUpdate){loseUpdate=false;const r=await realAutoFetch(input,options);loseRecovery=true;throw new TypeError('lost update')}if(String(input)==='/api/bootstrap'&&loseRecovery){loseRecovery=false;throw new TypeError('offline')}return realAutoFetch(input,options)}")
    edit('応答がない更新')
    client.wait("!autoSaveInFlight && $('#save-state').textContent==='保存できませんでした'")
    edit('応答がない更新の後も最新を保護')
    js("$('#note-form').requestSubmit()")
    saved(); assert body(new_id) == '応答がない更新の後も最新を保護'
    # Returning to the original text cannot hide a committed-but-unacknowledged edit.
    js('window.loseUpdate=true;window.loseRecovery=false')
    edit('応答がないまま元へ戻す途中の文章')
    client.wait("!autoSaveInFlight && $('#save-state').textContent==='保存できませんでした'")
    edit('応答がない更新の後も最新を保護')
    assert js('editorIsDirty()')
    assert js("(()=>{const e=new Event('beforeunload',{cancelable:true});window.dispatchEvent(e);return e.defaultPrevented})()")
    js('void goHome();true'); client.wait('!navigationPromise && state.activePageId===null')
    assert body(new_id) == '応答がない更新の後も最新を保護'
    js('window.fetch=realAutoFetch;selectNote(' + json.dumps(new_id) + ')')
    print('PASS autosave: lost create/update responses, safe retry with subsequent edits, no duplicate new notes')

    count = js('state.notes.length')
    js("startNewNote();openPage('dest')")
    assert js('state.notes.length') == count
    js("startNewNote();$('#note-form').requestSubmit()")
    saved()
    assert js('state.notes.length') == count + 1
    js('selectNote(' + json.dumps(new_id) + ')')

    # Images, documents, links and ordering use the same automatic save pipeline.
    pdf = folder / '自動保存.pdf'; pdf.write_bytes(sample_pdf())
    js("startNewNote();window.holdCreate=true;window.holdDocument=true;window.fetch=async(input,options)=>{const response=await realAutoFetch(input,options);if(String(input)==='/api/notes'&&holdCreate){holdCreate=false;await new Promise(resolve=>window.releaseCreate=resolve)}if(String(input).startsWith('/api/documents?')&&holdDocument){holdDocument=false;await new Promise(resolve=>window.releaseDocument=resolve)}return response}")
    edit('新規保存と同時に添付', '#note-title'); edit('添付先がずれない')
    client.wait("typeof releaseCreate==='function'")
    root = client.call('DOM.getDocument')['root']['nodeId']
    node = client.call('DOM.querySelector', {'nodeId': root, 'selector': '#document-file-input'})['nodeId']
    client.call('DOM.setFileInputFiles', {'nodeId': node, 'files': [str(pdf)]})
    client.wait("typeof releaseDocument==='function'")
    js('releaseCreate()')
    client.wait("state.activeNoteId!=='draft' && !autoSaveInFlight")
    js('releaseDocument()'); client.wait('activeImageUploads===0'); saved()
    assert js("editorBlocks.filter(b=>b.type==='document').length===1 && $('#block-error').classList.contains('hidden')")
    js('window.fetch=realAutoFetch;selectNote(' + json.dumps(new_id) + ')')
    print('PASS autosave: empty draft navigation creates no note, manual empty save retained, uploads during first creation stay in the same editor')
    png = folder / '自動保存.png'
    png.write_bytes(base64.b64decode('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aT1sAAAAASUVORK5CYII='))
    for selector, file in [('#image-file-input', png), ('#document-file-input', pdf)]:
        root = client.call('DOM.getDocument')['root']['nodeId']
        node = client.call('DOM.querySelector', {'nodeId': root, 'selector': selector})['nodeId']
        client.call('DOM.setFileInputFiles', {'nodeId': node, 'files': [str(file)]})
        client.wait('activeImageUploads===0'); saved()
    js("$('#add-url-block').click();window.linkId=editorBlocks.find(b=>b.type==='url').id;document.querySelector('[data-block-id=\"'+linkId+'\"] .block-heading').value='参考リンク';document.querySelector('[data-block-id=\"'+linkId+'\"] .block-content').value='https://example.com';rememberBlockDraft()")
    saved()
    ids = js('editorBlocks.map(b=>b.id)')
    image = js("editorBlocks.find(b=>b.type==='image')")
    document = js("editorBlocks.find(b=>b.type==='document')")
    assert ids[-2:] == ['legacy-memo', 'legacy-reflection']
    drag_page(client, document['id'], image['id'], 'before', block=True)
    saved()
    expected = js('JSON.stringify(editorBlocks)')
    js("window.realConfirm=window.confirm;window.confirm=()=>true")
    remove = "document.querySelector('[data-block-id=\"" + document['id'] + "\"] .block-action:last-child').click()"
    js(remove + ";$('#undo-block-delete').click()")
    assert js('JSON.stringify(editorBlocks)') == expected
    assert js("$('#undo-block-delete').textContent") == '元に戻す'
    js(remove); saved()
    assert js("$('#undo-block-delete').disabled")
    js('void openTrash();true'); client.wait('trashLoaded && state.trashOpen')
    entry = js('trashEntries.find(e=>e.rootId===' + json.dumps(document['id']) + ')')
    assert entry['kindLabel'] == '資料' and entry['remainingDays'] == 30
    js('openTrashRestore(trashEntries.find(e=>e.id===' + json.dumps(entry['id']) + "));$('#restore-trash-form').requestSubmit()")
    client.wait("!trashSaving && !$('#restore-trash-dialog').open")
    js('selectNote(' + json.dumps(new_id) + ')')
    assert js('JSON.stringify(editorBlocks)') == expected
    client.wait("document.querySelector('.block-image-button img').naturalWidth>0 && document.querySelector('.document-name')!==null")
    js("document.querySelector('.block-image-button').click()")
    assert js("$('#image-preview-dialog').open")
    js("$('#close-image-preview').click();window.confirm=realConfirm")
    print('PASS autosave: image/document/link addition and headings, native drag, undo before save, automatic trash movement, 30-day restore, existing image preview')

    edit('ノート削除前の最新の文章')
    expected = js('JSON.stringify(editorBlocks)')
    js("window.confirm=()=>true;$('#delete-note-button').click()")
    client.wait("!noteSaving && state.activeNoteId===null && !$('#delete-undo-notice').classList.contains('hidden')")
    js("$('#undo-trash-deletion').click()")
    client.wait('!noteSaving && state.activeNoteId===' + json.dumps(new_id))
    assert js('JSON.stringify(editorBlocks)') == expected
    js("void removePage(findPage('source'));true")
    client.wait("!pageSaving && !noteSaving && !findPage('source')")
    js("$('#undo-trash-deletion').click()")
    client.wait("!noteSaving && !!findPage('source') && !!findPage('child')")
    js('selectNote(' + json.dumps(new_id) + ');window.confirm=realConfirm')
    assert js('JSON.stringify(editorBlocks)') == expected
    print('PASS autosave deletion: latest edits saved before whole-note/page deletion, immediate Undo restores child pages, notes and attachments')

    # Regression: manual note move and ordering still preserve attachments and content.
    js("$('#move-note-button').click()")
    client.wait("$('#move-note-dialog').open")
    js("$('#move-note-page').value='dest';$('#move-note-form').requestSubmit()")
    client.wait("!noteSaving && state.activePageId==='dest' && !$('#move-note-dialog').open")
    assert js('JSON.stringify(editorBlocks)') == expected
    drag_page(client, new_id, 'target', 'before', note=True)
    js("openPage('source')")
    drag_page(client, 'dest', 'source', 'before')
    js('selectNote(' + json.dumps(new_id) + ')')
    restart(); client.reload()
    client.wait("typeof state!=='undefined' && state.notes.some(n=>n.id===" + json.dumps(new_id) + ")")
    js('selectNote(' + json.dumps(new_id) + ')'); saved()
    assert js('JSON.stringify(editorBlocks)') == expected
    assert js("notesForPage('dest').map(n=>n.id)")[:2] == [new_id, 'target']
    with closing(sqlite3.connect(database)) as connection:
        stored = connection.execute('SELECT stored_name FROM attachments WHERE id=?', [document['attachmentId']]).fetchone()[0]
        assert (database.parent / 'attachments' / stored).read_bytes() == pdf.read_bytes()
    print('PASS regression: manual save, page/note/block ordering, note page move, real restart keeps content/order/attachments')

    # The same content moved in another tab is not our successful save acknowledgement.
    original_title = js("$('#note-title').value")
    js("(async()=>{await api('/api/notes/update',{...editorValues('source'),id:" + json.dumps(new_id) + "})})()")
    edit(original_title + ' ', '#note-title')
    client.wait("!autoSaveInFlight && $('#save-state').textContent==='保存できませんでした'")
    with closing(sqlite3.connect(database)) as connection:
        assert connection.execute('SELECT page_id FROM notes WHERE id=?', [new_id]).fetchone()[0] == 'source'
    assert js('state.notes.find(n=>n.id===' + json.dumps(new_id) + ').pageId') == 'dest'
    edit(original_title, '#note-title')
    client.reload()
    client.wait("typeof state!=='undefined' && state.notes.some(n=>n.id===" + json.dumps(new_id) + ")")
    js('selectNote(' + json.dumps(new_id) + ')'); saved()

    # A concurrent tab changes the server snapshot: stale autosave must not overwrite it.
    js("(async()=>{await api('/api/notes/update',{id:" + json.dumps(new_id) + ",pageId:'dest',title:'別画面で更新',body:'別画面の文章'})})()")
    edit('こちらの未保存文章')
    client.wait("!autoSaveInFlight && $('#save-state').textContent==='保存できませんでした'")
    assert body(new_id) == '別画面の文章'
    assert js("$('#note-body').value==='こちらの未保存文章' && $('#save-error').textContent.includes('別の画面')")
    js('void goHome();true'); client.wait('!navigationPromise && !autoSaveInFlight')
    assert js('state.activeNoteId') == new_id
    print('PASS autosave conflict: concurrent-tab edit protected, local input retained and navigation blocked')


def main():
    root = Path(__file__).resolve().parents[3]
    candidates = [shutil.which('msedge'), shutil.which('google-chrome'), shutil.which('chromium'),
                  r'C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe',
                  r'C:\Program Files\Google\Chrome\Application\chrome.exe',
                  '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome']
    browser = next((item for item in candidates if item and Path(item).is_file()), None)
    if not browser:
        raise SystemExit('SKIP: installed Edge/Chrome not found')
    flags = {'creationflags': subprocess.CREATE_NO_WINDOW} if os.name == 'nt' else {'start_new_session': True}
    with tempfile.TemporaryDirectory(prefix='note-autosave-browser-') as temporary:
        folder = Path(temporary); project = folder / 'project with spaces'; project.mkdir()
        shutil.copytree(root / 'src/main', project / 'src/main'); shutil.copytree(root / 'lib', project / 'lib')
        for script in ['run.bat', 'run.sh']:
            shutil.copy2(root / script, project / script)
        data = project / 'data'; data.mkdir()
        encode = lambda value: base64.b64encode(value.encode()).decode()
        rows = [['P', 'source', '', 'Source'], ['P', 'dest', '', 'Destination'], ['P', 'child', 'source', 'Child'],
                ['N', 'note', 'source', 'Original', 'Body', 'Memo', 'Reflection', '100'],
                ['N', 'target', 'dest', 'Other', 'Other body', '', '', '100']]
        text = '\n'.join('\t'.join([row[0]] + [encode(value) for value in row[1:-1]] + ([row[-1]] if row[0] == 'N' else [encode(row[-1])])) for row in rows)
        (data / 'notebook.tsv').write_text(text, encoding='utf-8')
        http_port = port(); url = f'http://127.0.0.1:{http_port}'
        command = ['cmd.exe', '/d', '/c', 'run.bat', str(http_port)] if os.name == 'nt' else ['sh', 'run.sh', str(http_port)]
        server = chrome = client = None
        with (folder / 'server.log').open('wb') as log:
            def start_server():
                process = subprocess.Popen(command, cwd=project, stdout=log, stderr=log, **flags)
                deadline = time.monotonic() + 60
                while True:
                    try:
                        with urllib.request.urlopen(url + '/api/bootstrap', timeout=1):
                            return process
                    except OSError:
                        assert time.monotonic() < deadline and process.poll() is None, 'Server failed to start'
                        time.sleep(.1)

            def restart():
                nonlocal server
                stop(server); server = start_server()

            try:
                server = start_server(); profile = folder / 'browser-profile'
                chrome = subprocess.Popen([browser, '--headless=new', '--no-first-run', '--disable-background-networking',
                                           '--disable-component-update', '--disable-sync', '--remote-debugging-port=0',
                                           f'--user-data-dir={profile}', 'about:blank'], stdout=subprocess.DEVNULL, stderr=log, **flags)
                deadline = time.monotonic() + 30
                while not (profile / 'DevToolsActivePort').exists():
                    assert time.monotonic() < deadline and chrome.poll() is None
                    time.sleep(.1)
                debug_port = (profile / 'DevToolsActivePort').read_text().splitlines()[0]
                with urllib.request.urlopen(f'http://127.0.0.1:{debug_port}/json') as response:
                    target = next(item for item in json.load(response) if item['type'] == 'page')
                client = DevTools(target['webSocketDebuggerUrl']); client.call('Page.enable')
                client.call('Emulation.setDeviceMetricsOverride', {'width': 1400, 'height': 3000, 'deviceScaleFactor': 1, 'mobile': False})
                client.call('Page.navigate', {'url': url})
                client.wait("typeof state!=='undefined' && state.notes.length===2 && typeof saveEditor==='function'")
                from appearance_checks import check_appearance
                check_appearance(client, folder, data / 'notebook.db', restart)
                from planner_checks import check_planner
                check_planner(client, folder, data / 'notebook.db', restart, drag_page)
                check_autosave(client, folder, data / 'notebook.db', restart, url)
            finally:
                if client:
                    client.close()
                stop(chrome); stop(server)


if __name__ == '__main__':
    main()
