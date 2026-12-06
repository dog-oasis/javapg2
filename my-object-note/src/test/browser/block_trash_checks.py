"""Individual item trash checks against synthetic browser-test data."""
from contextlib import closing
import json
import sqlite3


def check_block_trash(client, database, restart_server):
    image = client.js("state.notes.flatMap(n=>n.blocks||[]).find(b=>b.type==='image').attachmentId")
    # Create an initialized fixture, so only intentional removals appear in trash.
    fixture = client.js("""(async()=>{
      const fields={pageId:'source',title:'Individual trash',blockCount:4,
        'block.0.id':'a','block.0.type':'text','block.0.heading':'文章見出し','block.0.content':'Saved A',
        'block.1.id':'pic','block.1.type':'image','block.1.heading':'スクリーンショット','block.1.attachmentId':IMAGE,
        'block.2.id':'url','block.2.type':'url','block.2.heading':'参考URL','block.2.content':'https://example.com',
        'block.3.id':'tail','block.3.type':'text','block.3.heading':'末尾','block.3.content':'Tail'};
      const n=await api('/api/notes',fields);state.notes.push(n);openPage('source');selectNote(n.id);return n.id;
    })()""".replace('IMAGE', json.dumps(image)))
    client.js("window.blockTrashConfirm=window.confirm;window.confirm=()=>true")
    assert client.js("$('#delete-note-button').textContent") == '削除'
    assert client.js("[...document.querySelectorAll('.block-action:last-child')].every(b=>b.textContent==='削除')")
    with closing(sqlite3.connect(database)) as connection:
        old_trash = connection.execute('SELECT COUNT(*) FROM trash_entries').fetchone()[0]
    client.js("document.querySelector('[data-block-id=a] .block-content').value='Edited before deletion';document.querySelector('[data-block-id=a] .block-action:last-child').click()")
    assert client.js("$('#block-undo-status').textContent.includes('ゴミ箱')")
    with closing(sqlite3.connect(database)) as connection:
        assert connection.execute('SELECT COUNT(*) FROM trash_entries').fetchone()[0] == old_trash
        assert connection.execute('SELECT COUNT(*) FROM note_blocks WHERE note_id=?', [fixture]).fetchone()[0] == 4
    client.js("$('#undo-block-delete').click()")
    assert client.js("document.querySelector('[data-block-id=a] .block-content').value") == 'Edited before deletion'
    client.js("for(const id of ['a','pic','url'])document.querySelector('[data-block-id='+id+'] .block-action:last-child').click()")
    with closing(sqlite3.connect(database)) as connection, connection:
        connection.execute("CREATE TRIGGER fail_individual_ui BEFORE UPDATE ON app_meta WHEN NEW.key='revision' BEGIN SELECT RAISE(ABORT,'test'); END")
    client.js("$('#note-form').requestSubmit()")
    client.wait('!noteSaving')
    assert client.js('editorBlocks.map(b=>b.id)') == ['tail']
    assert client.js('deletedBlocks.length') == 3
    with closing(sqlite3.connect(database)) as connection, connection:
        assert connection.execute('SELECT COUNT(*) FROM trash_entries').fetchone()[0] == old_trash
        assert connection.execute('SELECT COUNT(*) FROM note_blocks WHERE note_id=?', [fixture]).fetchone()[0] == 4
        connection.execute('DROP TRIGGER fail_individual_ui')
    client.js("$('#note-form').requestSubmit()")
    client.wait('!noteSaving')
    assert client.js("$('#undo-block-delete').disabled")
    restart_server()
    client.reload()
    client.wait("typeof state!=='undefined' && state.notes.some(n=>n.id===" + json.dumps(fixture) + ")")
    client.js("$('#trash-button').click()")
    client.wait('trashLoaded')
    client.js("window.blockTrashConfirm=window.confirm;window.confirm=()=>true")
    entries = client.js("trashEntries.filter(e=>e.type==='block' && e.originalParentId===" + json.dumps(fixture) + ")")
    assert len(entries) == 3
    assert {e['kindLabel'] for e in entries} == {'文章', '画像', 'URL'}
    assert all(e['canRestoreOriginal'] and e['remainingDays'] == 30 and e['noteIds'] == [] for e in entries)
    # Drafts in the destination are protected; restoring asks the user to save first.
    client.js("openPage('source');selectNote(" + json.dumps(fixture) + ");document.querySelector('[data-block-id=tail] .block-content').value='Unsaved destination';rememberBlockDraft();openTrash()")
    client.wait('trashLoaded')
    text = next(e for e in entries if e['rootId'] == 'a')
    open_text = "openTrashRestore(trashEntries.find(e=>e.id===" + json.dumps(text['id']) + "))"
    client.js(open_text + ";$('#restore-trash-form').requestSubmit()")
    assert client.js("$('#restore-trash-error').textContent.includes('先にノートを保存') && $('#restore-trash-dialog').open")
    client.js("$('#cancel-restore-trash').click();openPage('source');selectNote(" + json.dumps(fixture) + ")")
    assert client.js("document.querySelector('[data-block-id=tail] .block-content').value") == 'Unsaved destination'
    client.js("$('#note-form').requestSubmit()")
    client.wait('!noteSaving')
    client.js('openTrash()')
    client.wait('trashLoaded')
    for root in ['url', 'a', 'pic']:
        item = next(e for e in entries if e['rootId'] == root)
        client.js("openTrashRestore(trashEntries.find(e=>e.id===" + json.dumps(item['id']) + "));$('#restore-trash-form').requestSubmit()")
        client.wait('!trashSaving')
    client.js("openPage('source');selectNote(" + json.dumps(fixture) + ")")
    assert client.js('editorBlocks.map(b=>b.id)') == ['a', 'pic', 'url', 'tail']
    assert client.js('editorBlocks[0].content') == 'Edited before deletion'
    assert client.js('editorBlocks[3].content') == 'Unsaved destination'
    client.wait("document.querySelector('.block-image-button img').naturalWidth>0")
    print('PASS browser individual trash: labels, pre-save undo, atomic save failure/retry, reload, kinds, 30 days, draft protection, content and order restored')
    # Remove one saved item, then its source note: selection must offer notes, not pages.
    client.js("document.querySelector('[data-block-id=a] .block-action:last-child').click();$('#note-form').requestSubmit()")
    client.wait('!noteSaving')
    client.js("$('#delete-note-button').click()")
    client.wait('!noteSaving')
    client.js('openTrash()')
    client.wait('trashLoaded')
    client.js("openTrashRestore(trashEntries.find(e=>e.type==='block' && e.originalParentId===" + json.dumps(fixture) + "))")
    assert client.js("$('#restore-trash-destination').required && $('#restore-trash-description').textContent.includes('元のノートがありません')")
    target = client.js("state.notes.find(n=>n.id==='note').id")
    client.js("$('#restore-trash-destination').value=" + json.dumps(target) + ";$('#restore-trash-form').requestSubmit()")
    client.wait('!trashSaving')
    assert client.js("state.notes.find(n=>n.id===" + json.dumps(target) + ").blocks.some(b=>b.id==='a' && b.content==='Edited before deletion')")
    client.js('window.confirm=window.blockTrashConfirm')
    print('PASS browser individual trash: missing source note, note destination selection, fallback restoration preserves existing items')
