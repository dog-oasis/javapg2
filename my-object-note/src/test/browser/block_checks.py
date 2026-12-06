"""Block interaction checks using the existing temporary browser/server harness."""
import base64
from contextlib import closing
import json
import sqlite3
import sys


def check_blocks(client, folder, database, url, drag):
    client.call('Emulation.setDeviceMetricsOverride', {'width': 1200, 'height': 4000, 'deviceScaleFactor': 1, 'mobile': False})
    client.js("openPage('deep'); selectNote('note'); window.scrollTo(0,0)")
    assert client.js("editorBlocks.length") == 3
    client.js("document.querySelector('.block-heading').value='自由な見出し'; $('#note-body').value='文章を保護 🐦'; $('#note-title').dispatchEvent(new Event('input',{bubbles:true}))")
    drag(client, 'legacy-memo', 'legacy-body', 'before', block=True)
    assert client.js("editorBlocks.map(b=>b.id)") == ['legacy-memo', 'legacy-body', 'legacy-reflection']
    assert client.js("$('#note-body').value") == '文章を保護 🐦'
    assert client.js("editorBlocks.find(b=>b.id==='legacy-body').heading") == '自由な見出し'
    # 選択を切り替えても、未保存の文章・見出し・並び順を復元する。
    client.js("selectNote(notesForPage('deep').find(n=>n.id!=='note').id);selectNote('note')")
    assert client.js("$('#note-body').value") == '文章を保護 🐦'
    client.js("$('#add-text-block').click(); document.querySelector('[data-block-id=\"'+editorBlocks[newBlockPosition()-1].id+'\"] .block-content').value='追加した文章'; $('#add-url-block').click(); document.querySelector('[data-block-id=\"'+editorBlocks[newBlockPosition()-1].id+'\"] .block-content').value='https://example.com/path'; rememberBlockDraft(); renderBlocks()")
    assert client.js("document.querySelector('.note-block a').href") == 'https://example.com/path'
    screenshot = client.call('Page.captureScreenshot', {'format': 'png'})['data']
    image_path = folder / 'test screenshot.png'
    image_path.write_bytes(base64.b64decode(screenshot))
    # ファイル選択ダイアログへ渡されるのと同じFileListをブラウザーに設定する。
    root = client.call('DOM.getDocument')['root']['nodeId']
    node = client.call('DOM.querySelector', {'nodeId': root, 'selector': '#image-file-input'})['nodeId']
    client.call('DOM.setFileInputFiles', {'nodeId': node, 'files': [str(image_path)]})
    client.wait("activeImageUploads===0 && editorBlocks.filter(b=>b.type==='image').length===1")
    client.wait("document.querySelector('.block-image-button img').naturalWidth>0")
    client.js("document.querySelector('.block-image-button').click()")
    assert client.js("$('#image-preview-dialog').open")
    client.js("$('#close-image-preview').click()")
    print('PASS browser blocks: editable headings, text/URL additions, native block drag, draft restored on navigation, file chooser and image enlargement')
    # 実際の画像クリップボードとCtrl+V / Command+Vで貼り付ける。
    client.call('Browser.grantPermissions', {'origin': url, 'permissions': ['clipboardReadWrite', 'clipboardSanitizedWrite']})
    modifier = 4 if sys.platform == 'darwin' else 2
    client.js("(async()=>{await navigator.clipboard.writeText(' clipboard text');$('#note-body').focus();$('#note-body').setSelectionRange($('#note-body').value.length,$('#note-body').value.length)})()")
    for kind in ['keyDown', 'keyUp']:
        client.call('Input.dispatchKeyEvent', {'type': kind, 'key': 'v', 'code': 'KeyV', 'windowsVirtualKeyCode': 86, 'modifiers': modifier})
    client.wait("$('#note-body').value.endsWith(' clipboard text')")
    client.js("$('#note-body').value='文章を保護 🐦'")
    client.js("(async()=>{const blob=await (await fetch('data:image/png;base64," + screenshot + "')).blob();await navigator.clipboard.write([new ClipboardItem({'image/png':blob})]);$('#note-body').focus()})()")
    client.call('Input.dispatchKeyEvent', {'type': 'keyDown', 'key': 'v', 'code': 'KeyV', 'windowsVirtualKeyCode': 86, 'modifiers': modifier})
    client.call('Input.dispatchKeyEvent', {'type': 'keyUp', 'key': 'v', 'code': 'KeyV', 'windowsVirtualKeyCode': 86, 'modifiers': modifier})
    client.wait("activeImageUploads===0 && editorBlocks.filter(b=>b.type==='image').length===2")
    assert client.js("$('#note-body').value") == '文章を保護 🐦'
    # OSからのファイルドロップと同じネイティブイベントを送る。
    point = client.js("(()=>{const r=$('#note-body').getBoundingClientRect();return {x:r.left+50,y:r.top+50}})()")
    drag_data = {'items': [], 'files': [str(image_path)], 'dragOperationsMask': 1}
    for kind in ['dragEnter', 'dragOver', 'drop']:
        client.call('Input.dispatchDragEvent', {'type': kind, 'data': drag_data, **point})
    client.wait("activeImageUploads===0 && editorBlocks.filter(b=>b.type==='image').length===3")
    assert client.js("$('#note-body').value") == '文章を保護 🐦'
    print('PASS browser blocks: actual text/image clipboard paste shortcut and native file drop preserve typed text')
    # 項目削除の取消と確定。保存に失敗した場合は編集中の全項目と画像を保持する。
    client.js("window.realConfirm=window.confirm; window.confirm=()=>false; document.querySelector('.note-block .block-action:last-child').click()")
    assert client.js('editorBlocks.length') == 8
    client.js("window.confirm=()=>true; document.querySelector('[data-block-id=\"legacy-reflection\"] .block-action:last-child').click();window.confirm=realConfirm")
    assert client.js('editorBlocks.length') == 7
    before = client.js("rememberBlockDraft();JSON.stringify(editorBlocks)")
    with closing(sqlite3.connect(database)) as connection, connection:
        original_blocks = connection.execute('SELECT * FROM note_blocks ORDER BY note_id,list_order').fetchall()
        connection.execute("CREATE TRIGGER fail_block_browser BEFORE UPDATE ON app_meta WHEN NEW.key='revision' BEGIN SELECT RAISE(ABORT,'test'); END")
    client.js("$('#note-form').requestSubmit()")
    client.wait('!noteSaving')
    assert client.js('JSON.stringify(editorBlocks)') == before
    with closing(sqlite3.connect(database)) as connection, connection:
        assert connection.execute('SELECT * FROM note_blocks ORDER BY note_id,list_order').fetchall() == original_blocks
        connection.execute('DROP TRIGGER fail_block_browser')
    client.js("$('#note-form').requestSubmit()")
    client.wait('!noteSaving')
    assert client.js('JSON.stringify(editorBlocks)') == before
    with closing(sqlite3.connect(database)) as connection:
        assert connection.execute("SELECT COUNT(*) FROM note_blocks WHERE note_id='note'").fetchone()[0] == 7
        files = connection.execute('SELECT stored_name,byte_size FROM attachments').fetchall()
        assert len(files) == 3
        for name, size in files:
            assert (database.parent / 'attachments' / name).stat().st_size == size
    # 画像保存失敗・不正ファイルでも、保存済みノートや編集欄を変えない。
    with closing(sqlite3.connect(database)) as connection, connection:
        connection.execute("CREATE TRIGGER fail_image_browser BEFORE INSERT ON attachments BEGIN SELECT RAISE(ABORT,'test'); END")
    client.call('DOM.setFileInputFiles', {'nodeId': node, 'files': [str(image_path)]})
    client.wait("activeImageUploads===0 && !$('#block-error').classList.contains('hidden')")
    assert client.js('JSON.stringify(editorBlocks)') == before
    with closing(sqlite3.connect(database)) as connection, connection:
        connection.execute('DROP TRIGGER fail_image_browser')
    invalid_image = folder / 'invalid.png'
    invalid_image.write_text('not really an image')
    client.call('DOM.setFileInputFiles', {'nodeId': node, 'files': [str(invalid_image)]})
    client.wait("activeImageUploads===0 && !$('#block-error').classList.contains('hidden')")
    assert client.js('JSON.stringify(editorBlocks)') == before
    print('PASS browser blocks: delete cancel/confirm, save failure retains editing and DB, retry succeeds, failed image upload retains all items')
    return before
