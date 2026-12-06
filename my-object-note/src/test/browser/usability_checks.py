"""Trash browsing and addition placement using synthetic data and native browser events."""
import base64
from contextlib import closing
import json
from pathlib import Path
import shutil
import sqlite3
import sys


def check_usability(client, folder, database, url, restart_server, drag):
    def js_json(value):
        return json.dumps(value, ensure_ascii=False)

    def create_note(page, title, blocks=None, body=''):
        fields = {'pageId': page, 'title': title, 'body': body, 'memo': 'メモ内容', 'reflection': 'ふりかえり内容'}
        if blocks is not None:
            fields['blockCount'] = len(blocks)
            for i, block in enumerate(blocks):
                for key, value in block.items():
                    fields[f'block.{i}.{key}'] = value
        return client.js("(async()=>{const n=await api('/api/notes'," + js_json(fields) + ");state.notes.push(n);return n.id})()")

    def select(page, note):
        client.js('openPage(' + js_json(page) + ');selectNote(' + js_json(note) + ')')

    def save():
        client.js("$('#note-form').requestSubmit()")
        client.wait('!noteSaving')
        assert client.js('!blockDrafts.has(state.activeNoteId)'), client.js("$('#toast').textContent")

    def trash():
        client.js('openTrash()')
        client.wait('trashLoaded')

    def filter_trash(query='', kind='all'):
        client.js("$('#trash-search').value=" + js_json(query) + ";$('#trash-type-filter').value=" + js_json(kind) + ";$('#trash-search').dispatchEvent(new Event('input'))")

    def card(root):
        return "document.querySelector('[data-trash-id=\"'+trashEntries.find(e=>e.rootId===" + js_json(root) + ").id+'\"]')"

    def show_contents(root):
        client.js(card(root) + ".querySelector('summary').click()")
        client.wait(card(root) + ".querySelector('.trash-contents')!==null")

    def restore(root):
        client.js(card(root) + ".querySelector('.trash-actions .soft-button').click();$('#restore-trash-form').requestSubmit()")
        client.wait('!trashSaving')
        assert client.js("!$('#restore-trash-dialog').open"), client.js("$('#restore-trash-error').textContent")

    client.call('Emulation.setDeviceMetricsOverride', {'width': 1200, 'height': 4000, 'deviceScaleFactor': 1, 'mobile': False})
    pages = client.js("(async()=>{const root=await api('/api/pages',{name:'学習'});const child=await api('/api/pages',{name:'Java',parentId:root.id});state.pages.push(root,child);return {root:root.id,child:child.id}})()")
    page = pages['child']
    body = '今日の授業の冒頭です。\n' + '学んだ内容を確認します。' * 30 + '\n末尾だけの検索語 🐦 <img src=x onerror="window.trashUnsafe=true">'
    note = create_note(page, '復習ノート', body=body)
    select(page, note)
    assert client.js('editorBlocks.map(b=>b.id)') == ['legacy-body', 'legacy-memo', 'legacy-reflection']
    assert client.js("[...$('#block-list').children].map(el=>el.id||el.dataset.blockId)") == ['legacy-body', 'block-add-actions', 'legacy-memo', 'legacy-reflection']
    client.js("$('#add-text-block').click();window.addedText=editorBlocks.find(b=>!b.id.startsWith('legacy-')).id;document.querySelector('[data-block-id=\"'+addedText+'\"] .block-content').value='自由に追加した文章';$('#add-url-block').click();window.addedURL=editorBlocks.find(b=>b.type==='url').id;document.querySelector('[data-block-id=\"'+addedURL+'\"] .block-heading').value='授業の参考サイト';document.querySelector('[data-block-id=\"'+addedURL+'\"] .block-content').value='https://example.com/java?lesson=1';rememberBlockDraft()")
    image_a = folder / '配置テストA.png'
    image_b = folder / '配置テストB.png'
    shutil.copyfile(folder / 'test screenshot.png', image_a)
    shutil.copyfile(image_a, image_b)
    root = client.call('DOM.getDocument')['root']['nodeId']
    node = client.call('DOM.querySelector', {'nodeId': root, 'selector': '#image-file-input'})['nodeId']
    client.call('DOM.setFileInputFiles', {'nodeId': node, 'files': [str(image_a), str(image_b)]})
    client.wait("activeImageUploads===0 && editorBlocks.filter(b=>b.type==='image').length===2")
    assert client.js("editorBlocks.filter(b=>b.type==='image').map(b=>b.heading)") == [image_a.name, image_b.name]
    client.call('Browser.grantPermissions', {'origin': url, 'permissions': ['clipboardReadWrite', 'clipboardSanitizedWrite']})
    client.call('Page.bringToFront')
    client.call('Emulation.setFocusEmulationEnabled', {'enabled': True})
    encoded = base64.b64encode(image_a.read_bytes()).decode()
    client.js("(async()=>{const blob=await(await fetch('data:image/png;base64," + encoded + "')).blob();await navigator.clipboard.write([new ClipboardItem({'image/png':blob})]);$('#note-body').focus()})()")
    for kind in ['keyDown', 'keyUp']:
        client.call('Input.dispatchKeyEvent', {'type': kind, 'key': 'v', 'code': 'KeyV', 'windowsVirtualKeyCode': 86, 'modifiers': 4 if sys.platform == 'darwin' else 2})
    client.wait("activeImageUploads===0 && editorBlocks.filter(b=>b.type==='image').length===3")
    point = client.js("(()=>{const r=$('#note-body').getBoundingClientRect();return {x:r.left+30,y:r.top+30}})()")
    for kind in ['dragEnter', 'dragOver', 'drop']:
        client.call('Input.dispatchDragEvent', {'type': kind, 'data': {'items': [], 'files': [str(image_b)], 'dragOperationsMask': 1}, **point})
    client.wait("activeImageUploads===0 && editorBlocks.filter(b=>b.type==='image').length===4")
    ids = client.js('editorBlocks.map(b=>b.id)')
    assert ids[0] == 'legacy-body' and ids[-2:] == ['legacy-memo', 'legacy-reflection']
    assert client.js("[...$('#block-list').children].map(el=>el.id||el.dataset.blockId)") == ids[:-2] + ['block-add-actions'] + ids[-2:]
    assert client.js("$('#note-body').value") == body
    drag(client, ids[-3], ids[1], 'before', block=True)
    expected_order = client.js('editorBlocks.map(b=>b.id)')
    assert expected_order != ids
    before = client.js('rememberBlockDraft();JSON.stringify(editorBlocks)')
    with closing(sqlite3.connect(database)) as connection, connection:
        connection.execute("CREATE TRIGGER fail_placement BEFORE UPDATE ON app_meta WHEN NEW.key='revision' BEGIN SELECT RAISE(ABORT,'test'); END")
    client.js("$('#note-form').requestSubmit()")
    client.wait('!noteSaving')
    assert client.js('JSON.stringify(editorBlocks)') == before
    with closing(sqlite3.connect(database)) as connection, connection:
        assert connection.execute('SELECT blocks_initialized FROM notes WHERE id=?', [note]).fetchone()[0] == 0
        connection.execute('DROP TRIGGER fail_placement')
    save()
    restart_server()
    client.reload()
    client.wait("typeof state!=='undefined' && state.notes.some(n=>n.id===" + js_json(note) + ")")
    select(page, note)
    assert client.js('JSON.stringify(editorBlocks)') == before
    client.js('rememberBlockDraft();showBlockEditor(state.notes.find(n=>n.id===' + js_json(note) + '))')
    assert client.js('JSON.stringify(editorBlocks)') == before
    print('PASS browser addition placement: buttons between custom area and memo, text/URL, ordered multi-file selection, native clipboard/drop, free drag, save rollback and real restart preserve order')

    # Independently specified layouts verify that opening and adding never reorder existing rows.
    layouts = [
        ([], 0),
        (['legacy-memo', 'legacy-reflection'], 0),
        (['legacy-body', 'legacy-reflection'], 1),
        (['legacy-body', 'legacy-memo'], 1),
        (['legacy-memo', 'legacy-reflection', 'legacy-body'], 3),
        (['legacy-body', 'legacy-memo', 'legacy-reflection', 'existing'], 1),
        (['legacy-memo', 'legacy-body', 'existing', 'legacy-reflection'], 3),
        (['legacy-reflection', 'legacy-body', 'existing'], 3),
    ]
    for original, position in layouts:
        blocks = [{'id': id, 'type': 'text', 'heading': id, 'content': 'Keep ' + id} for id in original]
        target = create_note(page, '配置の境界テスト', blocks)
        select(page, target)
        assert client.js('editorBlocks.map(b=>b.id)') == original
        client.js("$('#add-text-block').click()")
        new_order = client.js('editorBlocks.map(b=>b.id)')
        assert new_order[:position] == original[:position] and new_order[position+1:] == original[position:]
        save()
    print('PASS browser addition placement: missing body/memo/reflection, empty note, moved body and existing custom rows after memo remain intact')

    client.js('window.usabilityConfirm=window.confirm;window.confirm=()=>true')
    select(page, note)
    client.js("$('#delete-note-button').click()")
    client.wait('!noteSaving')
    image_id = client.js('state.notes.find(n=>n.id===\'note\').blocks.find(b=>b.type===\'image\').attachmentId')
    individual = create_note(page, '検索用の個別項目', [
        {'id': 'text-item', 'type': 'text', 'heading': '文章の見出し', 'content': '個別文章の検索語'},
        {'id': 'image-item', 'type': 'image', 'heading': '個別スクリーンショット', 'attachmentId': image_id},
        {'id': 'url-item', 'type': 'url', 'heading': 'Java公式サイト', 'content': 'https://example.com/reference'}
    ])
    select(page, individual)
    client.js("while(editorBlocks.length)document.querySelector('.note-block .block-action:last-child').click()")
    save()
    tree = client.js("(async()=>{const p=await api('/api/pages',{name:'削除した教材',parentId:" + js_json(page) + "});const c=await api('/api/pages',{name:'子ページの演習',parentId:p.id});state.pages.push(p,c);return {parent:p.id,child:c.id}})()")
    child_note = create_note(tree['child'], '子ページのノート', body='ページ内の深い文章を検索する')
    client.js('removePage(findPage(' + js_json(tree['parent']) + '))')
    client.wait('!pageSaving && !noteSaving')
    restart_server()
    client.reload()
    client.wait("typeof state!=='undefined' && state.pages.some(p=>p.id===" + js_json(page) + ")")
    client.js('window.usabilityConfirm=window.confirm;window.confirm=()=>true')
    trash()
    with closing(sqlite3.connect(database)) as connection:
        before_db = database.read_bytes()
        before_files = connection.execute('SELECT id,stored_name,byte_size,sha256 FROM attachments ORDER BY id').fetchall()
    before_storage = sorted(path.name for path in (database.parent / 'attachments').iterdir())
    filter_trash('復習ノート', 'note')
    assert client.js("document.querySelectorAll('.trash-entry').length") == 1
    assert client.js(card(note) + ".querySelector('.trash-location').textContent") == '元の場所：学習 ＞ Java ＞ 復習ノート'
    excerpt = client.js(card(note) + ".querySelector('.trash-excerpt').textContent")
    assert excerpt.startswith('今日の授業の冒頭') and '末尾だけの検索語' not in excerpt
    assert client.js(card(note) + ".textContent.includes('授業の参考サイト') && " + card(note) + ".textContent.includes('https://example.com/java?lesson=1')")
    show_contents(note)
    assert client.js(card(note) + ".querySelector('.trash-contents').textContent.includes('末尾だけの検索語')")
    assert client.js(card(note) + ".querySelectorAll('input,textarea,[contenteditable]').length") == 0
    assert client.js("!window.trashUnsafe && !document.querySelector('img[onerror]')")
    client.js(card(note) + ".querySelector('.trash-thumbnails button').scrollIntoView({block:'center'})")
    client.wait(card(note) + ".querySelector('.trash-thumbnails img').naturalWidth>0")
    client.js(card(note) + ".querySelector('.trash-thumbnails button').click()")
    client.wait("$('#image-preview-dialog').open && $('#image-preview').naturalWidth>0")
    assert client.js("$('#image-preview').src.startsWith(location.origin+'/attachments/')")
    client.js("$('#close-image-preview').click()")
    for query in ['末尾だけの検索語', '配置テストA.png', 'ＪＡＶＡ', 'example.com/java']:
        filter_trash(query, 'note')
        assert client.js(card(note) + '!==null')
    for kind, expected in [('text', 'text-item'), ('image', 'image-item'), ('url', 'url-item')]:
        filter_trash('検索用の個別項目', kind)
        assert client.js("[...document.querySelectorAll('.trash-entry')].map(el=>trashEntries.find(e=>e.id===el.dataset.trashId).rootId)") == [expected]
    filter_trash('', 'document')
    assert client.js("$('#trash-result-count').textContent.startsWith('表示 0件') && $('#trash-list').textContent.includes('条件に合う項目がありません')")
    client.js("$('#empty-trash-button').click()")
    assert client.js("$('#permanent-delete-dialog').open && $('#permanent-delete-description').textContent.includes('ゴミ箱の'+trashEntries.length+'項目')")
    client.js("$('#cancel-permanent-delete').click()")
    filter_trash('ページ内の深い文章を検索する', 'page')
    assert client.js("document.querySelectorAll('.trash-entry').length") == 1
    show_contents(tree['parent'])
    assert client.js(card(tree['parent']) + ".textContent.includes('削除した教材 ＞ 子ページの演習') && " + card(tree['parent']) + ".textContent.includes('子ページのノート')")
    # Future document preview uses metadata/text only; no new upload or document execution.
    assert client.js("(()=>{const e=trashEntries.find(e=>e.rootId===" + js_json(note) + ");const file=e.attachments[0];const preview=trashBlockPreview({type:'pdf',heading:'将来の資料',content:'資料の説明',attachmentId:file.id},e);return preview.textContent.includes(file.name)&&preview.textContent.includes('資料の説明')&&!preview.querySelector('input,iframe,object')})()")
    with closing(sqlite3.connect(database)) as connection:
        assert before_db == database.read_bytes()
        assert connection.execute('SELECT id,stored_name,byte_size,sha256 FROM attachments ORDER BY id').fetchall() == before_files
    assert sorted(path.name for path in (database.parent / 'attachments').iterdir()) == before_storage
    filter_trash('復習ノート', 'note')
    restore(note)
    select(page, note)
    assert client.js('JSON.stringify(editorBlocks)') == before
    trash()
    filter_trash('ページ内の深い文章を検索する', 'page')
    restore(tree['parent'])
    assert client.js('state.notes.some(n=>n.id===' + js_json(child_note) + ')')
    client.js('window.confirm=window.usabilityConfirm')
    print('PASS browser trash browsing: excerpt/full text, thumbnail/enlargement, note contents, child pages, site names/URLs, hierarchy, full-text/file/path search, type filters, read-only data and no attachment copies, filtered restoration')
