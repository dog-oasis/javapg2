"""Theme settings, color contrast, persistence and responsive layouts on synthetic data only."""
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
    assert js("$('#home-banner').textContent.includes('My Object') && $('#home-banner').textContent.includes('Note')")
    assert js("!$('#home-banner').querySelector('img') && !$('#appearance-controls').querySelector('input[type=file]')")
    initial = settings()
    assert initial['theme'] == 'mocha-brown' and initial['accent'] == '#4d392e'
    open_settings()
    assert js("document.querySelectorAll('.theme-card').length") == 30
    assert js("document.querySelectorAll('.theme-group-title').length") == 4
    assert js("[...document.querySelectorAll('.theme-grid')].map(grid=>grid.children.length).join(',')") == '6,6,8,10'
    assert js("document.querySelectorAll('.theme-card .theme-swatches i').length") == 120

    # Exercise each supplied palette in both display modes, including the required pink, beige and two-color sets.
    theme_count = js('THEME_GROUPS.reduce((sum, group) => sum + group[1].length, 0)')
    assert theme_count == 30
    for mode in ['light', 'dark']:
        select('#appearance-mode', mode)
        for group_name, themes in js('THEME_GROUPS'):
            for theme in themes:
                theme_id, jp, english, main, secondary, support, background = theme
                js("document.querySelector('[data-theme=" + json.dumps(theme_id) + "]').click()")
                assert js("appearanceDraft.theme") == theme_id
                for prop, expected in [('accent', main), ('secondary', secondary), ('support', support), ('background', background)]:
                    assert js("getComputedStyle(document.documentElement).getPropertyValue('--" + ('accent' if prop == 'accent' else prop) + "').trim().toLowerCase()") == expected.lower()
                assert js("getComputedStyle(document.documentElement).getPropertyValue('--theme-background').trim().toLowerCase()") == background.lower()
                assert js("document.querySelector('[data-theme=" + json.dumps(theme_id) + "]').getAttribute('aria-pressed')==='true'")
                assert js("contrast(getComputedStyle(document.documentElement).getPropertyValue('--accent-text').trim(),getComputedStyle(document.documentElement).getPropertyValue('--white').trim())>=4.5")
                assert js("contrast(getComputedStyle(document.documentElement).getPropertyValue('--secondary-text').trim(),getComputedStyle(document.documentElement).getPropertyValue('--white').trim())>=4.5")
                assert js("contrast(getComputedStyle(document.documentElement).getPropertyValue('--accent-ink').trim(),getComputedStyle(document.documentElement).getPropertyValue('--accent').trim())>=4.5")
    js("$('#custom-background-picker').value='#223344';$('#custom-background-picker').dispatchEvent(new Event('input',{bubbles:true}))")
    assert js("appearanceDraft.theme==='custom' && getComputedStyle(document.documentElement).getPropertyValue('--theme-background').trim()==='#223344'")
    assert js("contrast(getComputedStyle(document.documentElement).getPropertyValue('--theme-ink').trim(),getComputedStyle(document.documentElement).getPropertyValue('--theme-background').trim())>=4.5")
    # Preview is in memory until explicitly saved; cancel restores the full original palette.
    assert settings() == initial, 'theme preview wrote persistent settings'
    select('#appearance-mode', 'system')
    client.call('Emulation.setEmulatedMedia', {'features': [{'name': 'prefers-color-scheme', 'value': 'dark'}]})
    client.wait("document.documentElement.dataset.mode==='dark'")
    client.call('Emulation.setEmulatedMedia', {'features': [{'name': 'prefers-color-scheme', 'value': 'light'}]})
    client.wait("document.documentElement.dataset.mode==='light'")
    client.call('Emulation.setEmulatedMedia', {'features': []})
    select('#appearance-font', 'xlarge')
    assert js("getComputedStyle(document.body).fontSize==='20px'")
    assert js("(()=>{const e=new Event('beforeunload',{cancelable:true});window.dispatchEvent(e);return e.defaultPrevented})()")
    js("$('#cancel-appearance').click()")
    assert js("document.documentElement.dataset.mode==='light' && document.documentElement.dataset.font==='standard'")
    assert settings() == initial
    print('PASS themes: all 30 palettes in light/dark, 4 categories and swatches, contrast >=4.5, live preview and cancel')

    # Theme previews do not rebuild note inputs or change note contents, order, or attachment settings.
    js("openPage('source');selectNote('note');window.appearanceInput=$('#note-body');appearanceInput.setSelectionRange(1,3)")
    original_blocks = js('JSON.stringify(editorBlocks)')
    open_settings(); select('#appearance-page', 'source'); select('#appearance-icon', 'star')
    assert js("document.querySelector('[data-page-id=\"source\"] .page-emoji').textContent==='☆'")
    assert js("$('#note-body')===appearanceInput && $('#note-body').selectionStart===1")
    select('#appearance-page', 'dest'); select('#appearance-icon', 'none')

    # Simulate an image already saved by an earlier version and ensure theme saves keep it and its bytes.
    original = base64.b64decode('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aT1sAAAAASUVORK5CYII=')
    upload = js("(async()=>{const b=Uint8Array.from(atob('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aT1sAAAAASUVORK5CYII='),c=>c.charCodeAt(0));return await (await fetch('/api/attachments?name=legacy-home-image.png',{method:'POST',headers:{'Content-Type':'application/octet-stream'},body:b})).json()})()")
    legacy = js("(async()=>{appearanceSaved=await api('/api/appearance',{...appearanceDraft,image:" + json.dumps('attachment:' + upload['id']) + "});appearanceDraft=structuredClone(appearanceSaved);applyAppearance(appearanceSaved);return appearanceSaved})()")
    appearance_saved_before = legacy
    select('#appearance-mode', 'dark'); select('#appearance-font', 'large')
    js("document.querySelector('[data-theme=\"blue-orange\"]').click()")
    save()
    saved = settings()
    assert saved['theme'] == 'blue-orange' and saved['mode'] == 'dark' and saved['font'] == 'large'
    assert saved['image'] == appearance_saved_before['image'], 'theme save overwrote prior home image data'
    assert js('JSON.stringify(editorBlocks)') == original_blocks
    with closing(sqlite3.connect(database)) as connection:
        stored = connection.execute('SELECT stored_name FROM attachments WHERE id=?', [upload['id']]).fetchone()[0]
    assert (database.parent / 'attachments' / stored).read_bytes() == original
    restart(); client.reload(); client.wait('appearanceLoaded && homeTasksLoaded')
    assert settings() == saved
    assert js("document.documentElement.dataset.mode==='dark' && customizedPageIcon('source')==='☆' && customizedPageIcon('dest')==='' && $('#home-banner').textContent.includes('My Object')")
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
    print('PASS theme persistence: custom legacy image kept, page icons, note data, restart, rollback/retry')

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
    js("$('#menu-toggle').click();$('#search').value='Source';$('#search').dispatchEvent(new Event('input',{bubbles:true}))")
    assert js("$('#page-tree').textContent.includes('Source') && !$('#page-tree').textContent.includes('Destination')")
    js("$('#search').value='';$('#search').dispatchEvent(new Event('input',{bubbles:true}));$('#menu-overlay').click();goHome()")
    js("$('#menu-toggle').click();$('.brand').click()")
    client.wait("!document.body.classList.contains('menu-open') && state.activePageId===null")
    capture('appearance-home-mobile.png')
    print('PASS responsive: 1440/1024/768/390px, 16/18/20px light/dark, mobile menu/page/search, no horizontal overflow')

    size(1440, 1000); open_settings()
    remote = js("api('/api/appearance',{...appearanceSaved,theme:'custom',accent:'#145678'})")
    select('#appearance-font', 'standard'); js("document.querySelector('[data-theme=\"forest-cream\"]').click()")
    js("$('#appearance-form').requestSubmit()")
    client.wait("!appearanceBusy && $('#appearance-status').textContent==='保存できませんでした'")
    assert settings() == remote
    js("$('#cancel-appearance').click()")
    open_settings(); js("$('#reset-appearance').click()")
    assert js("document.documentElement.dataset.font==='standard' && appearanceDraft.icons==='' && appearanceDraft.image===appearanceSaved.image")
    save()
    reset_expected = js('({...APPEARANCE_DEFAULTS,image:appearanceSaved.image})')
    assert js("appearanceValue(appearanceSaved)===appearanceValue(" + json.dumps(reset_expected) + ")")
    js('goHome()')
    size(1400, 3000)
    capture('appearance-home-light.png')
    print('PASS appearance conflict and reset: stale screen protected, defaults restored, prior image retained')
