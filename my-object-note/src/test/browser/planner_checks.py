"""Checklist, colors and home tasks, using only the harness's temporary data."""
import base64
from contextlib import closing
import json
from pathlib import Path
import sqlite3
from document_checks import sample_pdf


def check_planner(client, folder, database, restart, drag_page):
    js = client.js

    def edit(selector, value):
        js("(()=>{const input=document.querySelector(" + json.dumps(selector) + ");input.value=" + json.dumps(value) + ";input.dispatchEvent(new Event('input',{bubbles:true}))})()")

    def sql(statement):
        with closing(sqlite3.connect(database)) as connection, connection:
            connection.execute(statement)

    def home_saved():
        client.wait("homeTasksLoaded && !homeTaskFlight && !homeDirty() && $('#home-task-status').textContent==='✓ 保存済み'")

    def note_saved():
        client.wait("!autoSaveInFlight && !editorIsDirty() && $('#save-state').textContent==='✓ 保存済み'")

    def capture(name):
        build = Path(__file__).resolve().parents[3] / 'build'
        build.mkdir(exist_ok=True)
        (build / name).write_bytes(base64.b64decode(client.call('Page.captureScreenshot', {'captureBeyondViewport': False})['data']))

    client.wait('homeTasksLoaded')
    for selector, values in [('#today-tasks', ['提出物を確認 🐦', '読みかけの本', '翌日も残すタスク']), ('#daily-routines', ['朝のストレッチ', '机を片付ける'])]:
        for value in values:
            js('$(' + json.dumps(selector + ' .checklist-add') + ').click()')
            edit(selector + ' .checklist-row:last-child .checklist-text', value)
    js("$('#today-tasks .checklist-row input[type=checkbox]').click();$('#daily-routines .checklist-row input[type=checkbox]').click()")
    js("$('#today-tasks .checklist-row:last-child button[aria-label=\"チェック項目を上へ\"]').click()")
    home_saved()
    assert js("checklistDecode(homeTaskData.tasks).map(i=>i.text)") == ['提出物を確認 🐦', '翌日も残すタスク', '読みかけの本']
    assert js("getComputedStyle($('#today-tasks .done .checklist-text')).textDecorationLine.includes('line-through')")
    js("$('#daily-routines .checklist-row:last-child button[aria-label=\"チェック項目を削除\"]').click();$('#daily-routines .checklist-undo').click();$('#save-home-tasks').click()")
    home_saved()
    expected = js('JSON.stringify(homeTaskData)')
    restart(); client.reload(); home_saved()
    assert js('JSON.stringify(homeTaskData)') == expected
    print('PASS planner home: add/edit/check/progress/reorder/delete/undo/manual and automatic save/same-day restart')

    sql("CREATE TRIGGER fail_home_ui BEFORE UPDATE ON home_tasks_state BEGIN SELECT RAISE(ABORT,'failure'); END")
    edit('#today-tasks .checklist-text', '失敗しても残す入力')
    client.wait("!homeTaskFlight && $('#home-task-status').textContent==='保存できませんでした'")
    with closing(sqlite3.connect(database)) as connection:
        assert connection.execute('SELECT tasks FROM home_tasks_state').fetchone()[0] == json.loads(expected)['tasks']
    js("void openPage('source');true"); client.wait('!homeNavigationFlight')
    assert js("state.activePageId===null && $('#today-tasks .checklist-text').value==='失敗しても残す入力'")
    assert js("(()=>{const e=new Event('beforeunload',{cancelable:true});window.dispatchEvent(e);return e.defaultPrevented})()")
    sql('DROP TRIGGER fail_home_ui')
    js("$('#save-home-tasks').click()"); home_saved()
    assert js("$('#home-task-error').classList.contains('hidden')")

    # Hold a committed home response; newer editing and navigation must drain in order.
    js("window.realPlannerFetch=window.fetch;window.holdHome=true;window.fetch=async(input,options)=>{const response=await realPlannerFetch(input,options);if(String(input)==='/api/home-tasks'&&options.method==='POST'&&holdHome){holdHome=false;await new Promise(resolve=>window.releaseHome=resolve)}return response}")
    edit('#today-tasks .checklist-text', '保存待ちの内容')
    js("$('#save-home-tasks').click()")
    client.wait("typeof releaseHome==='function'")
    edit('#today-tasks .checklist-text', '保存中に追加した最新内容')
    js("void openPage('source');void openPage('dest');true")
    assert js('state.activePageId===null')
    js('releaseHome()'); client.wait("!homeNavigationFlight && state.activePageId==='dest'"); home_saved()
    js('window.fetch=realPlannerFetch;goHome()')
    sql("UPDATE home_tasks_state SET routine_date='1900-01-01'")
    js('refreshHomeTasks()'); home_saved()
    assert js("checklistDecode(homeTaskData.tasks)[0].done && checklistDecode(homeTaskData.tasks)[0].text==='保存中に追加した最新内容'")
    assert js("checklistDecode(homeTaskData.routines).length===2 && checklistDecode(homeTaskData.routines).every(i=>!i.done)")
    capture('planner-home.png')
    print('PASS planner home protection: SQL failure/close warning/navigation blocked/retry/new edits during saving/latest navigation/daily reset keeps tasks and routines')

    js("openPage('source');startNewNote();$('#add-checklist-block').click()")
    edit('#note-title', 'チェックリストと背景色')
    edit('.note-block .checklist-text', '準備する 🐦')
    js("$('.note-block .checklist-add').click()")
    edit('.note-block .checklist-row:last-child .checklist-text', '提出する')
    js("$('.note-block .checklist-row input[type=checkbox]').click();$('.note-block .checklist-row:last-child button[aria-label=\"チェック項目を上へ\"]').click()")
    note_saved()
    note_id = js('state.activeNoteId')
    checklist = js("editorBlocks.find(b=>b.type==='checklist')")
    assert js("$('.note-block .checklist-summary').textContent") == '1 / 2件完了（50%）'
    assert js("getComputedStyle($('.note-block .done .checklist-text')).textDecorationLine.includes('line-through')")
    drag_page(client, checklist['id'], 'legacy-body', 'before', block=True); note_saved()
    for color in ['', 'white', 'yellow', 'pink', 'green', 'blue', 'purple', 'beige', 'gray', '']:
        js("(()=>{const select=$('.note-block .block-color');select.value=" + json.dumps(color) + ";select.dispatchEvent(new Event('change',{bubbles:true}));$('#note-form').requestSubmit()})()")
        note_saved()
        assert js("editorBlocks[0].background || ''") == color
        with closing(sqlite3.connect(database)) as connection:
            assert connection.execute('SELECT background FROM note_blocks WHERE note_id=? AND id=?', [note_id, checklist['id']]).fetchone()[0] == color

    png = folder / 'チェック.png'; png.write_bytes(base64.b64decode('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aT1sAAAAASUVORK5CYII='))
    pdf = folder / '資料.pdf'; pdf.write_bytes(sample_pdf())
    for selector, file in [('#image-file-input', png), ('#document-file-input', pdf)]:
        root = client.call('DOM.getDocument')['root']['nodeId']
        node = client.call('DOM.querySelector', {'nodeId': root, 'selector': selector})['nodeId']
        client.call('DOM.setFileInputFiles', {'nodeId': node, 'files': [str(file)]})
        client.wait('activeImageUploads===0'); note_saved()
    js("$('#add-url-block').click()")
    edit('.note-block input.block-content[type=url]', 'https://example.com')
    js("editorBlocks.forEach(block=>{const row=document.querySelector('[data-block-id=\"'+block.id+'\"]');const color=row.querySelector('.block-color');color.value={text:'yellow',image:'pink',document:'green',url:'blue',checklist:'purple'}[block.type];color.dispatchEvent(new Event('change',{bubbles:true}))})")
    note_saved()
    expected_blocks = js('JSON.stringify(editorBlocks)')
    js("$('#move-note-button').click()"); client.wait("$('#move-note-dialog').open")
    js("$('#move-note-page').value='dest';$('#move-note-form').requestSubmit()")
    client.wait("!noteSaving && state.activePageId==='dest' && !$('#move-note-dialog').open")
    assert js('JSON.stringify(editorBlocks)') == expected_blocks
    capture('planner-note.png')
    print('PASS planner note: checklist editing/check/progress/item reorder, whole block native drag, all 8 colors and none, colors on text/image/document/link/checklist, page move')

    sql("CREATE TRIGGER fail_color_ui BEFORE UPDATE ON app_meta WHEN NEW.key='revision' BEGIN SELECT RAISE(ABORT,'failure'); END")
    js("const c=$('.note-block .block-color');c.value='beige';c.dispatchEvent(new Event('change',{bubbles:true}))")
    client.wait("!autoSaveInFlight && $('#save-state').textContent==='保存できませんでした'")
    assert js("editorBlocks[0].background==='beige'")
    with closing(sqlite3.connect(database)) as connection:
        assert connection.execute('SELECT background FROM note_blocks WHERE note_id=? AND id=?', [note_id, checklist['id']]).fetchone()[0] == 'purple'
    sql('DROP TRIGGER fail_color_ui'); js("$('#note-form').requestSubmit()"); note_saved()
    expected_blocks = js('JSON.stringify(editorBlocks)')
    remove = "document.querySelector('[data-block-id=\"" + checklist['id'] + "\"] .block-action:last-child').click()"
    js("window.realPlannerConfirm=window.confirm;window.confirm=()=>true;" + remove + ";$('#undo-block-delete').click()")
    assert js('JSON.stringify(editorBlocks)') == expected_blocks
    js(remove); note_saved(); js('openTrash()'); client.wait('trashLoaded')
    edit('#trash-search', '準備する')
    js("$('#trash-type-filter').value='checklist';$('#trash-type-filter').dispatchEvent(new Event('change'))")
    assert js("$('#trash-list').children.length===1")
    entry = js('trashEntries.find(e=>e.rootId===' + json.dumps(checklist['id']) + ')')
    assert entry['kindLabel'] == 'チェックリスト' and entry['remainingDays'] == 30
    js("$('#trash-list details').open=true")
    client.wait("$('#trash-list .trash-contents')!==null")
    assert js("[...$('#trash-list').querySelectorAll('input[type=checkbox]')].every(c=>c.disabled) && !$('#trash-list .checklist-text').matches('input')")
    assert js("getComputedStyle($('#trash-list .trash-block-preview')).backgroundColor") == 'rgb(242, 233, 218)'
    js('openTrashRestore(trashEntries.find(e=>e.id===' + json.dumps(entry['id']) + "));$('#restore-trash-form').requestSubmit()")
    client.wait("!trashSaving && !$('#restore-trash-dialog').open")
    js('selectNote(' + json.dumps(note_id) + ')')
    assert js('JSON.stringify(editorBlocks)') == expected_blocks
    restart(); client.reload(); client.wait('homeTasksLoaded')
    js('selectNote(' + json.dumps(note_id) + ')'); note_saved()
    assert js('JSON.stringify(editorBlocks)') == expected_blocks
    js("window.confirm=realPlannerConfirm") if js("typeof realPlannerConfirm!=='undefined'") else None
    js("$('#trash-search').value='';$('#trash-type-filter').value='all';goHome()")
    print('PASS planner protection: color save rollback and retry, delete/undo, 30-day checklist trash/read-only content/search/filter/restore, actual restart preserves checks/order/colors/attachments')
