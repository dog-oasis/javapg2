"""Document uploads, native previews/downloads and trash ordering with synthetic files."""
from contextlib import closing
import json
import sqlite3
import time
import urllib.request
import zipfile


def sample_pdf():
    text = 'BT /F1 18 Tf 30 130 Td (My Object Note document test) Tj ET\n'
    objects = ['<< /Type /Catalog /Pages 2 0 R >>', '<< /Type /Pages /Kids [3 0 R] /Count 1 >>',
               '<< /Type /Page /Parent 2 0 R /MediaBox [0 0 300 200] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>',
               '<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>', f'<< /Length {len(text)} >>\nstream\n{text}endstream']
    data = '%PDF-1.4\n'
    offsets = []
    for i, obj in enumerate(objects):
        offsets.append(len(data))
        data += f'{i+1} 0 obj\n{obj}\nendobj\n'
    xref = len(data)
    data += 'xref\n0 6\n0000000000 65535 f \n' + ''.join(f'{offset:010d} 00000 n \n' for offset in offsets)
    return (data + f'trailer\n<< /Size 6 /Root 1 0 R >>\nstartxref\n{xref}\n%%EOF\n').encode('ascii')


def check_documents(client, folder, database, url, restart, drag):
    dump = json.dumps
    client.call('Emulation.setFocusEmulationEnabled', {'enabled': True})
    setup = client.js("(async()=>{const p=await api('/api/pages',{name:'資料のテスト'});const other=await api('/api/pages',{name:'資料の移動先'});state.pages.push(p,other);const n=await api('/api/notes',{pageId:p.id,title:'資料機能テスト',body:'元の本文を保護',memo:'メモ',reflection:'感想'});state.notes.push(n);openPage(p.id);selectNote(n.id);return {page:p.id,other:other.id,note:n.id}})()")
    page, other, note = setup['page'], setup['other'], setup['note']
    assert client.js("['add-text-block','add-image-block','add-document-block','add-url-block'].map(id=>document.getElementById(id).textContent)") == ['＋ 文章を追加', '＋ 画像ファイルを選ぶ', '＋ 資料を追加', '＋ リンクを追加']
    pdf = folder / '授業資料.pdf'; pdf.write_bytes(sample_pdf())
    word = folder / '授業ノート.docx'
    with zipfile.ZipFile(word, 'w', zipfile.ZIP_DEFLATED) as archive:
        archive.writestr('[Content_Types].xml', '<?xml version="1.0"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/></Types>')
        archive.writestr('_rels/.rels', '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>')
        archive.writestr('word/document.xml', '<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body><w:p><w:r><w:t>Document test</w:t></w:r></w:p></w:body></w:document>')
    csv = folder / '集計表.csv'; csv.write_bytes('項目,値\nJava,100'.encode('cp932'))
    odt = folder / '共通文書.odt'
    with zipfile.ZipFile(odt, 'w', zipfile.ZIP_DEFLATED) as archive:
        archive.writestr('mimetype', 'application/vnd.oasis.opendocument.text')
        archive.writestr('content.xml', '<office:document-content xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"><office:body><office:text/></office:body></office:document-content>')
    bad = folder / 'test.exe'; bad.write_bytes(b'MZ blocked')
    sources = {file.name: file.read_bytes() for file in [pdf, word, csv, odt]}

    def choose(files):
        root = client.call('DOM.getDocument')['root']['nodeId']
        node = client.call('DOM.querySelector', {'nodeId': root, 'selector': '#document-file-input'})['nodeId']
        client.call('DOM.setFileInputFiles', {'nodeId': node, 'files': [str(file) for file in files]})
        client.wait('activeImageUploads===0')

    choose([bad])
    assert client.js("!$('#block-error').classList.contains('hidden') && $('#block-error').textContent.includes('追加できません')")
    client.js("$('#add-text-block').click()")
    assert client.js("$('#block-error').classList.contains('hidden') && $('#note-body').value==='元の本文を保護'")
    client.js("blockError('以前のエラー');$('#add-url-block').click();window.cloudLink=editorBlocks.find(b=>b.type==='url').id;document.querySelector('[data-block-id=\"'+cloudLink+'\"] .block-heading').value='Google スプレッドシート';document.querySelector('[data-block-id=\"'+cloudLink+'\"] .block-content').value='https://docs.google.com/spreadsheets/d/example';rememberBlockDraft()")
    assert client.js("$('#block-error').classList.contains('hidden')")
    with closing(sqlite3.connect(database)) as connection, connection:
        before = connection.execute('SELECT COUNT(*) FROM attachments').fetchone()[0]
        connection.execute("CREATE TRIGGER fail_document_ui BEFORE INSERT ON attachments BEGIN SELECT RAISE(ABORT,'test'); END")
    choose([pdf])
    assert client.js("!$('#block-error').classList.contains('hidden') && editorBlocks.every(b=>b.type!=='document')")
    with closing(sqlite3.connect(database)) as connection, connection:
        assert connection.execute('SELECT COUNT(*) FROM attachments').fetchone()[0] == before
        connection.execute('DROP TRIGGER fail_document_ui')
    choose([pdf, word])
    client.wait("document.querySelectorAll('.document-name').length===2")
    assert client.js("$('#block-error').classList.contains('hidden')")
    point = client.js("(()=>{const r=$('#note-body').getBoundingClientRect();return {x:r.left+30,y:r.top+30}})()")
    for kind in ['dragEnter', 'dragOver', 'drop']:
        client.call('Input.dispatchDragEvent', {'type': kind, 'data': {'items': [], 'files': [str(csv), str(odt)], 'dragOperationsMask': 1}, **point})
    client.wait("activeImageUploads===0 && editorBlocks.filter(b=>b.type==='document').length===4")
    client.wait("document.querySelectorAll('.document-name').length===4")
    documents = client.js("editorBlocks.filter(b=>b.type==='document')")
    assert [block['heading'] for block in documents] == [pdf.name, word.name, csv.name, odt.name]
    pdf_block, word_block, csv_block, odt_block = documents
    assert client.js('editorBlocks.map(b=>b.id).slice(-2)') == ['legacy-memo', 'legacy-reflection']
    client.js("document.querySelector('[data-block-id=\"" + pdf_block['id'] + "\"] .block-heading').value='授業のPDF資料';rememberBlockDraft()")
    drag(client, csv_block['id'], word_block['id'], 'before', block=True)
    expected = client.js('JSON.stringify(editorBlocks)')
    with closing(sqlite3.connect(database)) as connection, connection:
        connection.execute("CREATE TRIGGER fail_document_save_ui BEFORE UPDATE ON app_meta WHEN NEW.key='revision' BEGIN SELECT RAISE(ABORT,'test'); END")
    client.js("$('#note-form').requestSubmit()")
    client.wait('!noteSaving')
    assert client.js('JSON.stringify(editorBlocks)') == expected
    with closing(sqlite3.connect(database)) as connection, connection:
        assert connection.execute('SELECT blocks_initialized FROM notes WHERE id=?', [note]).fetchone()[0] == 0
        connection.execute('DROP TRIGGER fail_document_save_ui')
    client.js("$('#note-form').requestSubmit()")
    client.wait('!noteSaving && !blockDrafts.has(state.activeNoteId)')
    client.js("$('#move-note-button').click();$('#move-note-page').value=" + dump(other) + ";$('#move-note-form').requestSubmit()")
    client.wait('!noteSaving && state.activePageId===' + dump(other))
    restart(); client.reload()
    client.wait("typeof state!=='undefined' && state.notes.some(n=>n.id===" + dump(note) + ")")
    client.js('openPage(' + dump(other) + ');selectNote(' + dump(note) + ')')
    client.wait("document.querySelectorAll('.document-name').length===4")
    assert client.js('JSON.stringify(editorBlocks)') == expected
    assert client.js("$('#note-form').textContent.includes('DOCX形式') && $('#note-form').textContent.includes('ODT形式')")
    print('PASS browser documents: button names, cloud link, unsafe-file rejection, errors cleared, chooser/drop ordered in body area, upload/save rollback, headings, drag, page move and real restart')

    def click_link(selector):
        client.call('Page.bringToFront')
        client.js('document.querySelector(' + dump(selector) + ').scrollIntoView({block:"center"})')
        point = client.js('(()=>{const r=document.querySelector(' + dump(selector) + ').getBoundingClientRect();return {x:r.left+r.width/2,y:r.top+r.height/2}})()')
        client.call('Input.dispatchMouseEvent', {'type': 'mousePressed', 'button': 'left', 'buttons': 1, 'clickCount': 1, **point})
        client.call('Input.dispatchMouseEvent', {'type': 'mouseReleased', 'button': 'left', 'buttons': 0, 'clickCount': 1, **point})

    def preview(block, kind):
        targets = {target['targetId'] for target in client.call('Target.getTargets')['targetInfos']}
        click_link('[data-block-id="' + block['id'] + '"] .document-preview')
        deadline = time.monotonic() + 15
        while True:
            new = [target for target in client.call('Target.getTargets')['targetInfos'] if target['type'] == 'page' and target['targetId'] not in targets]
            if new:
                break
            assert time.monotonic() < deadline, 'Preview tab did not open'
            time.sleep(.05)
        target_id = new[0]['targetId']
        debug_port = client.socket.getpeername()[1]
        with urllib.request.urlopen(f'http://127.0.0.1:{debug_port}/json') as response:
            address = next(target['webSocketDebuggerUrl'] for target in json.load(response) if target['id'] == target_id)
        viewer = type(client)(address)
        try:
            viewer.wait("document.readyState==='complete'")
            if kind == 'pdf':
                viewer.wait("document.contentType==='application/pdf' || document.querySelector('embed[type=\"application/pdf\"]')!==null")
            else:
                viewer.wait("document.body.textContent.includes('項目,値')")
                assert viewer.js("document.contentType==='text/plain' && !document.querySelector('script')")
        finally:
            viewer.close(); client.call('Target.closeTarget', {'targetId': target_id}); client.call('Page.bringToFront')

    preview(pdf_block, 'pdf'); preview(csv_block, 'text')
    downloads = folder / 'downloads'; downloads.mkdir()
    client.call('Browser.setDownloadBehavior', {'behavior': 'allow', 'downloadPath': str(downloads)})
    click_link('[data-block-id="' + word_block['id'] + '"] .document-download')
    deadline = time.monotonic() + 15
    while not (downloads / word.name).exists() or list(downloads.glob('*.crdownload')):
        assert time.monotonic() < deadline, 'Document download did not finish'
        time.sleep(.05)
    assert (downloads / word.name).read_bytes() == sources[word.name]
    print('PASS browser documents: native PDF viewer, Japanese CSV preview, actual DOCX download with original filename and exact bytes')

    client.js('window.documentConfirm=window.confirm;window.confirm=()=>true')
    remove_pdf = "document.querySelector('[data-block-id=\"" + pdf_block['id'] + "\"] .block-action:last-child').click()"
    client.js(remove_pdf + ";$('#undo-block-delete').click()")
    assert client.js('JSON.stringify(editorBlocks)') == expected
    for block in [pdf_block, csv_block]:
        client.js("document.querySelector('[data-block-id=\"" + block['id'] + "\"] .block-action:last-child').click();$('#note-form').requestSubmit()")
        client.wait('!noteSaving && !blockDrafts.has(state.activeNoteId)')
        time.sleep(.02)
    client.js('openTrash()'); client.wait('trashLoaded')
    assert client.js("$('#trash-sort').value") == 'newest'
    client.js("$('#trash-search').value='資料機能テスト';$('#trash-type-filter').value='document';$('#trash-search').dispatchEvent(new Event('input'))")
    entries = client.js('trashEntries.filter(e=>e.type===\'block\' && e.originalParentId===' + dump(note) + ')')
    assert len(entries) == 2 and entries[0]['deletedAt'] < entries[1]['deletedAt']
    card_ids = lambda: client.js("[...document.querySelectorAll('.trash-entry')].map(e=>e.dataset.trashId)")
    assert card_ids() == [entries[1]['id'], entries[0]['id']]
    client.js("$('#trash-sort').value='oldest';$('#trash-sort').dispatchEvent(new Event('change'))")
    assert card_ids() == [entries[0]['id'], entries[1]['id']]
    client.js("$('#trash-search').value='授業のPDF資料';$('#trash-search').dispatchEvent(new Event('input'))")
    assert card_ids() == [entries[0]['id']]
    client.js("document.querySelector('.trash-entry summary').click()")
    client.wait("document.querySelector('.trash-contents .document-preview')!==null")
    assert client.js("document.querySelector('.trash-contents').textContent.includes('授業資料.pdf')")
    for entry in entries:
        client.js("$('#trash-search').value='資料機能テスト';$('#trash-search').dispatchEvent(new Event('input'));openTrashRestore(trashEntries.find(e=>e.id===" + dump(entry['id']) + "));$('#restore-trash-form').requestSubmit()")
        client.wait('!trashSaving')
        assert client.js("!$('#restore-trash-dialog').open")
    client.js('openPage(' + dump(other) + ');selectNote(' + dump(note) + ')')
    assert client.js('JSON.stringify(editorBlocks)') == expected
    for file in [pdf, word, csv, odt]:
        assert file.read_bytes() == sources[file.name]
    with closing(sqlite3.connect(database)) as connection:
        for block in documents:
            stored = connection.execute('SELECT stored_name FROM attachments WHERE id=?', [block['attachmentId']]).fetchone()[0]
            assert (database.parent / 'attachments' / stored).read_bytes() == sources[block['heading']]
    client.js('window.confirm=window.documentConfirm')
    print('PASS browser documents/trash: undo before save, separate soft deletion, newest/oldest switching with search/filter/preview, restoration retains order, stored and original files unchanged')
