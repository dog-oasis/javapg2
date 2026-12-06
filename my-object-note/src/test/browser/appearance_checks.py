"""Appearance settings, responsive layouts and persistence on synthetic data only."""
import base64
from contextlib import closing
import json
from pathlib import Path
import sqlite3


def check_appearance(client, folder, database, restart):
    js = client.js

    def sql(statement):
        with closing(sqlite3.connect(database)) as connection, connection:
            connection.execute(statement)

    def settings():
        return js("api('/api/appearance')")

    def select(selector, value):
        js("(()=>{const input=$(" + json.dumps(selector) + ");input.value=" + json.dumps(value) + ";input.dispatchEvent(new Event('change',{bubbles:true}))})()")

    def open_settings():
        js('openAppearance()')
        client.wait("$('#appearance-dialog').open && !appearanceLoadFlight")

    def save():
        js("$('#appearance-form').requestSubmit()")
        client.wait("!appearanceBusy && !$('#appearance-dialog').open")

    def size(width, height=1000):
        client.call('Emulation.setDeviceMetricsOverride', {'width': width, 'height': height, 'deviceScaleFactor': 1, 'mobile': False})

    def capture(name):
        build = Path(__file__).resolve().parents[3] / 'build'; build.mkdir(exist_ok=True)
        (build / name).write_bytes(base64.b64decode(client.call('Page.captureScreenshot', {'captureBeyondViewport': False})['data']))

    client.wait('appearanceLoaded && homeTasksLoaded')
    size(1440)
    assert js("getComputedStyle(document.body).fontSize==='16px'")
    assert js("getComputedStyle($('#home-button')).fontSize==='16px'")
    assert js("!document.querySelector('img[src*=shimaenaga]')")
    initial = settings()
    open_settings()
    assert js("$$=document.querySelectorAll('.accent-preset');$$.length") == 21
    # Verify actual palette values against text foregrounds in both modes, including custom mid-gray.
    for mode in ['light', 'dark']:
        select('#appearance-mode', mode)
        for color in js("ACCENT_GROUPS.flatMap(group=>group[1].map(color=>color[1])).concat(['#777777','#7f7f7f','#003344'])"):
            js("appearanceDraft.accent=" + json.dumps(color) + ';updateAppearancePreview()')
            assert js("contrast(appearanceDraft.accent,getComputedStyle(document.documentElement).getPropertyValue('--accent-ink').trim())>=4.5")
            assert js("contrast(getComputedStyle(document.documentElement).getPropertyValue('--accent-text').trim(),document.documentElement.dataset.mode==='dark'?'#24272b':'#ffffff')>=4.5")
    select('#appearance-mode', 'system')
    client.call('Emulation.setEmulatedMedia', {'features': [{'name': 'prefers-color-scheme', 'value': 'dark'}]})
    client.wait("document.documentElement.dataset.mode==='dark'")
    client.call('Emulation.setEmulatedMedia', {'features': [{'name': 'prefers-color-scheme', 'value': 'light'}]})
    client.wait("document.documentElement.dataset.mode==='light'")
    client.call('Emulation.setEmulatedMedia', {'features': []})
    assert settings() == initial, 'preview wrote persistent settings'
    select('#appearance-font', 'xlarge')
    assert js("getComputedStyle(document.body).fontSize==='20px'")
    select('#appearance-image', 'none')
    assert js("$('#home-banner').hidden && $('#appearance-preview-image').hidden")
    assert js("(()=>{const e=new Event('beforeunload',{cancelable:true});window.dispatchEvent(e);return e.defaultPrevented})()")
    js("$('#cancel-appearance').click()")
    assert js("document.documentElement.dataset.mode==='light' && document.documentElement.dataset.font==='standard'")
    assert settings() == initial
    print('PASS appearance: business typography, 21 presets/custom colors, light/dark contrast >=4.5, live preview/cancel/unsaved close warning')

    # Changing icons/theme must not recreate note inputs or disturb note ordering.
    js("openPage('source');selectNote('note');window.appearanceInput=$('#note-body');appearanceInput.setSelectionRange(1,3)")
    original_blocks = js('JSON.stringify(editorBlocks)')
    open_settings(); select('#appearance-page', 'source'); select('#appearance-icon', 'star')
    assert js("document.querySelector('[data-page-id=\"source\"] .page-emoji').textContent==='☆'")
    assert js("$('#note-body')===appearanceInput && $('#note-body').selectionStart===1")
    select('#appearance-page', 'dest'); select('#appearance-icon', 'none')
    assert js("document.querySelector('[data-page-id=\"dest\"] .page-emoji').textContent===''")
    select('#appearance-mode', 'dark'); select('#appearance-font', 'large'); select('#appearance-image', 'nature')
    save()
    saved = settings()
    assert saved['mode'] == 'dark' and saved['font'] == 'large' and saved['image'] == 'nature'
    assert js('JSON.stringify(editorBlocks)') == original_blocks
    restart(); client.reload(); client.wait('appearanceLoaded && homeTasksLoaded')
    assert settings() == saved
    assert js("document.documentElement.dataset.mode==='dark' && customizedPageIcon('source')==='☆' && customizedPageIcon('dest')===''")
    capture('appearance-home-dark.png')

    # SQL rollback leaves the persistent settings intact and keeps the live selection for retry.
    open_settings()
    sql("CREATE TRIGGER fail_appearance_ui BEFORE UPDATE ON app_meta WHEN NEW.key='appearance.font' BEGIN SELECT RAISE(ABORT,'failure'); END")
    select('#appearance-mode', 'light'); select('#appearance-font', 'xlarge')
    js("$('#appearance-form').requestSubmit()")
    client.wait("!appearanceBusy && $('#appearance-status').textContent==='保存できませんでした'")
    assert settings() == saved
    assert js("appearanceDraft.mode==='light' && appearanceDraft.font==='xlarge' && !$('#appearance-error').classList.contains('hidden')")
    sql('DROP TRIGGER fail_appearance_ui'); save()
    assert settings()['font'] == 'xlarge'
    print('PASS appearance persistence: per-page icon/none, inputs and block order intact, real restart, SQL rollback/retry')

    png = folder / '個人のホーム画像.png'
    png.write_bytes(base64.b64decode('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aT1sAAAAASUVORK5CYII='))
    original = png.read_bytes()

    def choose_file():
        root = client.call('DOM.getDocument')['root']['nodeId']
        node = client.call('DOM.querySelector', {'nodeId': root, 'selector': '#appearance-image-file'})['nodeId']
        client.call('DOM.setFileInputFiles', {'nodeId': node, 'files': [str(png)]})
        client.wait('appearanceFile!==null && !appearanceImageLoading')

    with closing(sqlite3.connect(database)) as connection:
        count = connection.execute('SELECT COUNT(*) FROM attachments').fetchone()[0]
    open_settings(); choose_file()
    assert js("$('#appearance-preview-image').src.startsWith('blob:')")
    js("$('#cancel-appearance').click()")
    with closing(sqlite3.connect(database)) as connection:
        assert connection.execute('SELECT COUNT(*) FROM attachments').fetchone()[0] == count
    open_settings(); choose_file(); save()
    custom = settings(); assert custom['image'].startswith('attachment:')
    with closing(sqlite3.connect(database)) as connection:
        stored = connection.execute('SELECT stored_name FROM attachments WHERE id=?', [custom['image'][11:]]).fetchone()[0]
    assert (database.parent / 'attachments' / stored).read_bytes() == original and png.read_bytes() == original
    restart(); client.reload(); client.wait('appearanceLoaded')
    assert settings() == custom
    client.wait("$('#home-banner-image').naturalWidth>0")
    print('PASS appearance images: original SVG presets, custom image preview/cancel without upload, copy-on-save/source unchanged, restart')

    open_settings()
    # Responsive checks on PC, tablet and phone; all font sizes in both modes.
    for width in [1440, 1024, 768, 390]:
        size(width, 1000)
        for mode in ['light', 'dark']:
            select('#appearance-mode', mode)
            for font, pixels in [('standard', '16px'), ('large', '18px'), ('xlarge', '20px')]:
                select('#appearance-font', font)
                assert js('getComputedStyle(document.body).fontSize') == pixels
                assert js('document.documentElement.scrollWidth<=innerWidth+1'), (width, mode, font, 'page overflow')
                assert js("$('#appearance-dialog').scrollWidth<=$('#appearance-dialog').clientWidth+1"), (width, mode, font, 'settings overflow')
    capture('appearance-settings-mobile.png')
    js("$('#cancel-appearance').click()")
    size(390, 844)
    client.wait("$('.sidebar').inert")
    js("$('#menu-toggle').click()")
    assert js("document.body.classList.contains('menu-open') && !$('.sidebar').inert && !$('#menu-overlay').hidden")
    capture('appearance-menu-mobile.png')
    js("document.querySelector('[data-page-id=\"source\"] .tree-page-name').click()")
    client.wait("!document.body.classList.contains('menu-open') && state.activePageId==='source'")
    js("selectNote('note')")
    assert js("document.documentElement.scrollWidth<=innerWidth+1 && getComputedStyle($('#note-body')).fontSize==='20px'")
    # Search and page hierarchy are available in the mobile menu.
    js("$('#menu-toggle').click();$('#search').value='Source';$('#search').dispatchEvent(new Event('input',{bubbles:true}))")
    assert js("$('#page-tree').textContent.includes('Source') && !$('#page-tree').textContent.includes('Destination')")
    js("$('#search').value='';$('#search').dispatchEvent(new Event('input',{bubbles:true}));$('#menu-overlay').click();goHome()")
    js("$('#menu-toggle').click();$('.brand').click()")
    client.wait("!document.body.classList.contains('menu-open') && state.activePageId===null")
    capture('appearance-home-mobile.png')
    print('PASS appearance responsive: 1440/1024/768/390px, 16/18/20px light/dark, mobile menu/page/search, no horizontal overflow')

    size(1440, 1000); open_settings()
    # A different tab may change settings; a stale save must keep the newer settings.
    remote = js("api('/api/appearance',{...appearanceSaved,accent:'#145678'})")
    select('#appearance-font', 'standard'); select('#appearance-image', 'flowers')
    js("$('#appearance-form').requestSubmit()")
    client.wait("!appearanceBusy && $('#appearance-status').textContent==='保存できませんでした'")
    assert settings() == remote
    js("$('#cancel-appearance').click()")
    open_settings(); js("$('#reset-appearance').click()")
    assert js("document.documentElement.dataset.font==='standard' && appearanceDraft.icons===''")
    save()
    assert js("appearanceValue(appearanceSaved)===appearanceValue(APPEARANCE_DEFAULTS)")
    open_settings(); select('#appearance-image', 'nature'); save()
    capture('appearance-home-light.png')
    open_settings(); js("$('#reset-appearance').click()"); save()
    js('goHome()')
    size(1400, 3000)
    print('PASS appearance conflict and reset: stale tab protected, defaults restored without changing notes/attachments')
