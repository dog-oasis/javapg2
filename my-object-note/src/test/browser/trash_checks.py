"""Trash UI checks run only against the harness's synthetic data."""
from contextlib import closing
import json
import sqlite3


def check_trash(client, database):
    client.js("openPage('deep');selectNote('note'); window.realTrashConfirm=window.confirm;window.confirm=()=>true")
    client.js("$('#note-body').value='削除前の未保存文章 🐦';rememberBlockDraft()")
    original_ids = client.js('editorBlocks.map(b=>b.id)')
    client.js("document.querySelector('[data-block-id=\"legacy-body\"] .block-action:last-child').click()")
    assert client.js("!document.querySelector('#note-body') && !$('#undo-block-delete').disabled")
    client.js("$('#undo-block-delete').click()")
    assert client.js("$('#note-body').value") == '削除前の未保存文章 🐦'
    assert client.js('editorBlocks.map(b=>b.id)') == original_ids
    image_id = client.js("editorBlocks.find(b=>b.type==='image').attachmentId")
    block_id = client.js("editorBlocks.find(b=>b.type==='image').id")
    client.js("document.querySelector('[data-block-id=\"" + block_id + "\"] .block-action:last-child').click(); selectNote(notesForPage('deep').find(n=>n.id!=='note').id);selectNote('note');$('#undo-block-delete').click()")
    assert client.js('editorBlocks.map(b=>b.id)') == original_ids
    client.wait("[...document.querySelectorAll('.block-image-button img')].every(img=>img.complete && img.naturalWidth>0)")
    assert client.js("$('#delete-note-button').getBoundingClientRect().top - document.querySelector('#note-form button[type=submit]').getBoundingClientRect().top > 100")
    client.js("window.confirm=()=>false;$('#delete-note-button').click()")
    assert client.js("state.notes.some(n=>n.id==='note') && $('#note-body').value==='削除前の未保存文章 🐦'")
    client.js("window.confirm=message=>{window.lastDeleteMessage=message;return true};$('#delete-note-button').click()")
    client.wait("!noteSaving && !state.notes.some(n=>n.id==='note')")
    assert client.js("lastDeleteMessage.includes('30日')")
    client.js("$('#trash-button').click()")
    client.wait('trashLoaded && state.trashOpen')
    entry_id = client.js("trashEntries.find(e=>e.rootId==='note').id")
    assert client.js("!$('#trash-view').classList.contains('hidden') && $('#trash-view').textContent.includes('削除した項目は30日後に完全に削除されます')")
    assert client.js("trashBytes>0 && trashEntries.find(e=>e.rootId==='note').remainingDays===30")
    open_restore = "document.querySelector('[data-trash-id=\"" + entry_id + "\"] .soft-button').click()"
    client.js(open_restore)
    assert client.js("$('#restore-trash-dialog').open && !$('#restore-trash-destination').required")
    client.js("$('#cancel-restore-trash').click()")
    assert client.js("!$('#restore-trash-dialog').open && trashEntries.some(e=>e.rootId==='note')")
    # SQL失敗時、復元と完全削除はいずれも元のゴミ箱と画像を保持する。
    with closing(sqlite3.connect(database)) as connection, connection:
        before_trash = connection.execute('SELECT * FROM trash_entries ORDER BY rowid').fetchall()
        before_attachments = connection.execute('SELECT * FROM attachments ORDER BY id').fetchall()
        connection.execute("CREATE TRIGGER fail_ui_trash BEFORE UPDATE ON app_meta WHEN NEW.key='revision' BEGIN SELECT RAISE(ABORT,'test'); END")
    client.js(open_restore + ";$('#restore-trash-form').requestSubmit()")
    client.wait("!trashSaving && !$('#restore-trash-error').classList.contains('hidden')")
    assert client.js("$('#restore-trash-dialog').open && !state.notes.some(n=>n.id==='note')")
    client.js("$('#cancel-restore-trash').click();document.querySelector('[data-trash-id=\"" + entry_id + "\"] .delete-note-button').click()")
    assert client.js("$('#permanent-delete-dialog').open && document.activeElement.id==='cancel-permanent-delete'")
    client.js("$('#cancel-permanent-delete').click()")
    assert client.js("trashEntries.some(e=>e.rootId==='note')")
    client.js("document.querySelector('[data-trash-id=\"" + entry_id + "\"] .delete-note-button').click();$('#permanent-delete-form').requestSubmit()")
    client.wait("!trashSaving && !$('#permanent-delete-error').classList.contains('hidden')")
    assert client.js("$('#permanent-delete-dialog').open && trashEntries.some(e=>e.rootId==='note')")
    with closing(sqlite3.connect(database)) as connection, connection:
        assert connection.execute('SELECT * FROM trash_entries ORDER BY rowid').fetchall() == before_trash
        assert connection.execute('SELECT * FROM attachments ORDER BY id').fetchall() == before_attachments
        connection.execute('DROP TRIGGER fail_ui_trash')
    client.js("$('#cancel-permanent-delete').click();" + open_restore + ";$('#restore-trash-form').requestSubmit()")
    client.wait("!trashSaving && state.notes.some(n=>n.id==='note')")
    client.js("openPage('deep');selectNote('note')")
    assert client.js("$('#note-body').value") == '削除前の未保存文章 🐦'
    client.wait("[...document.querySelectorAll('.block-image-button img')].every(img=>img.complete && img.naturalWidth>0)")
    print('PASS browser trash: block delete undo for text/image across navigation, separated buttons, cancel deletion, days/capacity, restore/purge confirmations and SQL rollback')

    # 子・孫ページの2つのノートを未保存のまま切り替え、ページごと保管して復元する。
    tree = client.js("(async()=>{const p=await api('/api/pages',{name:'Container'});const c=await api('/api/pages',{name:'Branch',parentId:p.id});const l=await api('/api/pages',{name:'Leaf',parentId:c.id});state.pages.push(p,c,l);const ids=[];for(const pageId of [c.id,l.id]){const n=await api('/api/notes',{pageId,title:'Tree note',body:'Body',blockCount:2,'block.0.id':'legacy-body','block.0.type':'text','block.0.heading':'本文','block.0.content':'Body','block.1.id':'image','block.1.type':'image','block.1.attachmentId':" + json.dumps(image_id) + "});state.notes.push(n);ids.push(n.id)}return {parent:p.id,branch:c.id,leaf:l.id,notes:ids}})()")
    parent, branch, leaf = tree['parent'], tree['branch'], tree['leaf']
    first, second = tree['notes']
    client.js("openPage(" + json.dumps(branch) + ");selectNote(" + json.dumps(first) + ");$('#note-body').value='Branch draft';rememberBlockDraft();openPage(" + json.dumps(leaf) + ");selectNote(" + json.dumps(second) + ");$('#note-body').value='Leaf draft';rememberBlockDraft();removePage(findPage(" + json.dumps(branch) + "))")
    client.wait('!pageSaving && !noteSaving')
    assert client.js("!findPage(" + json.dumps(branch) + ") && !findPage(" + json.dumps(leaf) + ")")
    client.js("$('#trash-button').click()")
    client.wait('trashLoaded')
    branch_trash = client.js("trashEntries.find(e=>e.rootId===" + json.dumps(branch) + ").id")
    assert client.js("trashEntries.find(e=>e.rootId===" + json.dumps(branch) + ").pageCount===2")
    client.js("openTrashRestore(trashEntries.find(e=>e.id===" + json.dumps(branch_trash) + "));$('#restore-trash-form').requestSubmit()")
    client.wait('!trashSaving')
    assert client.js("findPage(" + json.dumps(leaf) + ").parentId===" + json.dumps(branch))
    with closing(sqlite3.connect(database)) as connection:
        assert connection.execute('SELECT body FROM notes WHERE id=?', [first]).fetchone()[0] == 'Branch draft'
        assert connection.execute('SELECT body FROM notes WHERE id=?', [second]).fetchone()[0] == 'Leaf draft'
    # 所属ページを先に完全削除しても、別のゴミ箱項目のノートは復元先を選べる。
    client.js("openPage(" + json.dumps(leaf) + ");selectNote(" + json.dumps(second) + ");$('#delete-note-button').click()")
    client.wait('!noteSaving')
    client.js("removePage(findPage(" + json.dumps(leaf) + "))")
    client.wait('!pageSaving && !noteSaving')
    client.js("$('#trash-button').click()")
    client.wait('trashLoaded')
    client.js("confirmPermanentDelete(trashEntries.find(e=>e.rootId===" + json.dumps(leaf) + "));$('#permanent-delete-form').requestSubmit()")
    client.wait('!trashSaving')
    client.js("openTrashRestore(trashEntries.find(e=>e.rootId===" + json.dumps(second) + "))")
    assert client.js("$('#restore-trash-destination').required && $('#restore-trash-description').textContent.includes('所属ページがありません')")
    client.js("$('#restore-trash-destination').value='source';$('#restore-trash-form').requestSubmit()")
    client.wait('!trashSaving')
    assert client.js("state.notes.find(n=>n.id===" + json.dumps(second) + ").pageId==='source'")
    # ページの親がなくなった場合は、一番上の階層へ復元できる。
    client.js("removePage(findPage(" + json.dumps(branch) + "))")
    client.wait('!pageSaving && !noteSaving')
    client.js("removePage(findPage(" + json.dumps(parent) + "))")
    client.wait('!pageSaving && !noteSaving')
    client.js("$('#trash-button').click()")
    client.wait('trashLoaded')
    client.js("confirmPermanentDelete(trashEntries.find(e=>e.rootId===" + json.dumps(parent) + "));$('#permanent-delete-form').requestSubmit()")
    client.wait('!trashSaving')
    client.js("openTrashRestore(trashEntries.find(e=>e.rootId===" + json.dumps(branch) + "));$('#restore-trash-destination').value='@root';$('#restore-trash-form').requestSubmit()")
    client.wait('!trashSaving')
    assert client.js("findPage(" + json.dumps(branch) + ").parentId===null")
    print('PASS browser trash: page/child/note drafts retained in DB, tree restore, missing note/page parent destination selection, shared images kept')

    # 空にする操作のキャンセル・確定と、再起動で確認するための保管項目。
    client.js("openPage('source');selectNote(" + json.dumps(second) + ");$('#delete-note-button').click()")
    client.wait('!noteSaving')
    client.js("$('#trash-button').click()")
    client.wait('trashLoaded')
    count = client.js('trashEntries.length')
    client.js("$('#empty-trash-button').click()")
    assert client.js("$('#permanent-delete-dialog').open")
    client.js("$('#cancel-permanent-delete').click()")
    assert client.js('trashEntries.length') == count
    client.js("$('#empty-trash-button').click();$('#permanent-delete-form').requestSubmit()")
    client.wait('!trashSaving && trashEntries.length===0')
    assert client.js("trashBytes===0 && $('#empty-trash-button').disabled")
    with closing(sqlite3.connect(database)) as connection:
        name = connection.execute('SELECT stored_name FROM attachments WHERE id=?', [image_id]).fetchone()[0]
        assert (database.parent / 'attachments' / name).exists()
    client.js("openPage(" + json.dumps(branch) + ");selectNote(" + json.dumps(first) + ");$('#delete-note-button').click()")
    client.wait('!noteSaving')
    client.js("$('#trash-button').click()")
    client.wait('trashLoaded')
    result = client.js('({ids:trashEntries.map(e=>e.id),noteCount:state.notes.length})')
    client.js('window.confirm=window.realTrashConfirm')
    print('PASS browser trash: empty confirmation/cancel, complete empty, shared active image protected; retained item ready for real restart')
    return result
