const APPEARANCE_DEFAULTS = { theme: "mocha-brown", accent: "#4D392E", secondary: "#806047", support: "#D8BDA1", background: "#F4F0EA", mode: "light", font: "standard", image: "desk", icons: "", version: 0 };
const THEME_GROUPS = [
  ["定番・ビジネス系", [
    ["modern-navy", "モダンネイビー", "Modern Navy", "#23364E", "#38577D", "#B4C7DF", "#F2F4F7"],
    ["mocha-brown", "モカブラウン", "Mocha Brown", "#4D392E", "#806047", "#D8BDA1", "#F4F0EA"],
    ["urban-black", "アーバンブラック", "Urban Black", "#222222", "#494949", "#BCA57C", "#F2F2F2"],
    ["forest-green", "フォレストグリーン", "Forest Green", "#30483F", "#507460", "#B4C6A3", "#F0F3ED"],
    ["greige", "グレージュ", "Greige", "#504940", "#746B5C", "#C9C1B4", "#F7F5F1"],
    ["charcoal", "チャコール", "Charcoal", "#343B43", "#59636E", "#B7C1CA", "#F1F3F5"]
  ]],
  ["上品・ニュアンスカラー", [
    ["salmon-pink", "サーモンピンク", "Salmon Pink", "#D98C80", "#82766D", "#F0D2C7", "#FCF6F2"],
    ["champagne-beige", "シャンパンベージュ", "Champagne Beige", "#C6AD80", "#54483A", "#E7D8BC", "#FAF7EF"],
    ["rose-beige", "ローズベージュ", "Rose Beige", "#704E50", "#98636D", "#D7B4B3", "#FAF5F3"],
    ["lavender-mist", "ラベンダーミスト", "Lavender Mist", "#514366", "#74638F", "#D6CDE8", "#F5F3FA"],
    ["ice-blue", "アイスブルー", "Ice Blue", "#294654", "#3D738B", "#BBD8E7", "#F1F7FA"],
    ["sage", "セージ", "Sage", "#465747", "#657C65", "#C4D3BE", "#F3F6EF"]
  ]],
  ["マンスリーカラー｜Monthly Colors", [
    ["monthly-new-year", "1月　お正月", "New Year", "#B51F30", "#F3C445", "#171717", "#F3E8D8"],
    ["monthly-valentine", "2月　バレンタイン", "Valentine", "#B71932", "#743B31", "#F87FA9", "#FFF2F2"],
    ["monthly-mimosa", "3月　桜", "Cherry Blossom", "#CB477F", "#FF9DBE", "#FAD9DA", "#FFF3F7"],
    ["monthly-sakura", "4月　春の花畑", "Spring Flowers", "#E76FA5", "#6AC7ED", "#FFDA45", "#FFF9EB"],
    ["monthly-fresh-green", "5月　新緑と青空", "Green & Sky", "#00834E", "#52C7EF", "#99DB67", "#E9FADE"],
    ["monthly-hydrangea", "6月　紫陽花", "Hydrangea", "#6246C8", "#79BCF9", "#C4A0EA", "#EDE3FF"],
    ["monthly-star-festival", "7月　トロピカル", "Tropical", "#007E9D", "#FFCC32", "#FF856A", "#DDFBF8"],
    ["monthly-summer-ocean", "8月　夏祭り・かき氷", "Summer Festival", "#1648AB", "#F04450", "#87DFFD", "#F0FAFF"],
    ["monthly-moonlight", "9月　お月見", "Moon Viewing", "#343A78", "#F8D36A", "#B8B9DE", "#FFF5D9"],
    ["monthly-halloween", "10月　ハロウィン", "Halloween", "#512879", "#FF922E", "#171717", "#EDE5F4"],
    ["monthly-autumn-leaves", "11月　紅葉", "Autumn Leaves", "#A92B3A", "#F29038", "#D7AF48", "#FADBA6"],
    ["monthly-christmas", "12月　クリスマス", "Christmas", "#C51E32", "#00633D", "#EFC34F", "#FFF5ED"]
  ]],
  ["おしゃれなバイカラー", [
    ["chocolate-orange", "チョコレートオレンジ", "Chocolate Orange", "#493128", "#D77C36", "#E9C5A3", "#FAF5EE"],
    ["blue-orange", "ブルーオレンジ", "Blue Orange", "#254D78", "#ED913E", "#B9CDE0", "#F3F6FA"],
    ["navy-champagne", "ネイビーシャンパン", "Navy Champagne", "#23344D", "#C5AB77", "#DFD5C4", "#F5F5F3"],
    ["olive-mustard", "オリーブマスタード", "Olive Mustard", "#505D40", "#C3A044", "#D5D9C4", "#F7F6EF"],
    ["bordeaux-rose", "ボルドーローズ", "Bordeaux Rose", "#632F43", "#C48D9F", "#EAD2D9", "#FBF5F7"],
    ["black-copper", "ブラックカッパー", "Black Copper", "#292929", "#BA7956", "#DCC5B5", "#F4F2EF"],
    ["teal-coral", "ティールコーラル", "Teal Coral", "#245B60", "#E18B78", "#B8D4CF", "#F1F7F5"],
    ["lavender-navy", "ラベンダーネイビー", "Lavender Navy", "#A99AC8", "#333E60", "#DED6EC", "#F7F5FC"],
    ["charcoal-terracotta", "チャコールテラコッタ", "Charcoal Terracotta", "#343434", "#B86C52", "#E4C4B5", "#F7F3EF"],
    ["forest-cream", "フォレストクリーム", "Forest Cream", "#31483A", "#E6D5AF", "#C5D0C0", "#FAF8EF"]
  ]]
];
const PAGE_ICON_CHOICES = { auto: ["自動（標準）", "▤"], none: ["アイコンなし", ""], folder: ["フォルダー", "▤"], work: ["仕事", "▣"], book: ["学習・読書", "▥"], calendar: ["カレンダー", "▦"], check: ["チェック", "☑"], code: ["コード", "⌘"], chart: ["資料", "▧"], star: ["スター", "☆"], leaf: ["植物", "♧"], heart: ["ハート", "♡"] };
const appearanceDialog = $("#appearance-dialog");
let appearanceSaved = { ...APPEARANCE_DEFAULTS }, appearanceDisplayed = appearanceSaved;
let appearanceDraft = null, appearanceLoaded = false, appearanceLoadFlight = null, appearanceBusy = false;
let appearanceIcons = new Map(), appearanceAppliedIcons = "", appearanceOpening = false;
const darkPreference = window.matchMedia("(prefers-color-scheme: dark)");
const compactMenu = window.matchMedia("(max-width: 800px)");

function appearanceValue(settings) { return JSON.stringify([settings.theme, settings.accent.toLowerCase(), settings.secondary.toLowerCase(), settings.support.toLowerCase(), settings.background.toLowerCase(), settings.mode, settings.font, settings.image, settings.icons]); }
function appearanceDirty() { return Boolean(appearanceDraft && appearanceValue(appearanceDraft) !== appearanceValue(appearanceSaved)); }
function appearanceDecodeIcons(value) {
  return new Map(value ? value.split("\n").map(line => { const [encoded, icon] = line.split("\t"); return [new TextDecoder().decode(Uint8Array.from(atob(encoded), c => c.charCodeAt(0))), icon]; }) : []);
}
function appearanceEncodeIcons(icons) {
  return [...icons].sort(([a], [b]) => a.localeCompare(b)).map(([id, icon]) => btoa(Array.from(new TextEncoder().encode(id), c => String.fromCharCode(c)).join("")) + "\t" + icon).join("\n");
}
function customizedPageIcon(id) { return PAGE_ICON_CHOICES[appearanceIcons.get(id) || "auto"]?.[1] ?? "▤"; }
function rgb(hex) { return [1, 3, 5].map(index => parseInt(hex.slice(index, index + 2), 16)); }
function mixColor(a, b, weight) { return "#" + rgb(a).map((part, i) => Math.round(part * (1 - weight) + rgb(b)[i] * weight).toString(16).padStart(2, "0")).join(""); }
function luminance(color) { return rgb(color).map(value => { value /= 255; return value <= .04045 ? value / 12.92 : ((value + .055) / 1.055) ** 2.4; }).reduce((sum, value, index) => sum + value * [.2126, .7152, .0722][index], 0); }
function contrast(a, b) { const x = luminance(a), y = luminance(b); return (Math.max(x, y) + .05) / (Math.min(x, y) + .05); }
function readableAccent(accent, background) {
  const target = luminance(background) > .4 ? "#171717" : "#ffffff";
  for (let amount = 0; amount <= 1; amount += .025) { const candidate = mixColor(accent, target, amount); if (contrast(candidate, background) >= 4.5) return candidate; }
  return target;
}
function readableLogoAccent(accent, background) {
  const target = contrast("#ffffff", background) >= contrast("#000000", background) ? "#ffffff" : "#000000";
  for (let amount = 0; amount <= 1; amount += .025) { const candidate = mixColor(accent, target, amount); if (contrast(candidate, background) >= 4.5) return candidate; }
  return target;
}
// Monthly presets keep their id when their four colors are revised, so a saved monthly choice shows the current preset.
const MONTHLY_THEMES = new Map(THEME_GROUPS[2][1].map(([id, , , accent, secondary, support, background], index) => [id, { month: index + 1, accent, secondary, support, background }]));
function withMonthlyColors(settings) {
  const preset = MONTHLY_THEMES.get(settings.theme);
  return preset ? { ...settings, accent: preset.accent.toLowerCase(), secondary: preset.secondary.toLowerCase(), support: preset.support.toLowerCase(), background: preset.background.toLowerCase() } : settings;
}
function readableOn(color, backgrounds) {
  const target = luminance(backgrounds[0]) > .4 ? "#171717" : "#ffffff";
  for (let amount = 0; amount <= 1; amount += .025) { const candidate = mixColor(color, target, amount); if (backgrounds.every(background => contrast(candidate, background) >= 4.5)) return candidate; }
  return target;
}
function applyAppearance(settings) {
  const oldIcons = appearanceAppliedIcons; appearanceAppliedIcons = settings.icons; appearanceDisplayed = settings;
  appearanceIcons = appearanceDecodeIcons(settings.icons);
  const dark = settings.mode === "dark" || (settings.mode === "system" && darkPreference.matches);
  const root = document.documentElement;
  const lightCanvas = luminance(settings.background) > .30;
  const ink = lightCanvas ? "#292725" : "#f1eee9";
  const card = mixColor(settings.background, lightCanvas ? "#ffffff" : "#08090a", lightCanvas ? .50 : .12);
  const canvas = dark ? "#24272b" : card;
  const monthly = MONTHLY_THEMES.get(settings.theme);
  // A near-black third color (January, October) is used as a seasonal stripe; tints then come from the second color.
  const tint = monthly && luminance(settings.support) < .18 ? settings.secondary : settings.support;
  root.dataset.mode = dark ? "dark" : "light"; root.dataset.font = settings.font;
  if (monthly) root.dataset.palette = "monthly"; else delete root.dataset.palette;
  document.querySelectorAll(".brand-banner-index b").forEach(index => { index.textContent = String(monthly ? monthly.month : 1).padStart(2, "0"); });
  root.style.setProperty("--theme-background", settings.background);
  root.style.setProperty("--theme-card", card);
  root.style.setProperty("--theme-ink", ink);
  root.style.setProperty("--theme-muted", mixColor(ink, settings.background, .22));
  root.style.setProperty("--theme-surface", lightCanvas ? mixColor(settings.background, tint, .24) : mixColor(settings.background, "#08090a", .20));
  root.style.setProperty("--theme-sidebar", lightCanvas ? mixColor(settings.background, settings.accent, .08) : mixColor(settings.background, "#08090a", .10));
  root.style.setProperty("--theme-line", mixColor(settings.background, tint, lightCanvas ? .48 : .30));
  root.style.setProperty("--accent", settings.accent);
  root.style.setProperty("--secondary", settings.secondary);
  root.style.setProperty("--support", settings.support);
  root.style.setProperty("--tertiary", settings.support);
  root.style.setProperty("--accent-ink", contrast(settings.accent, "#ffffff") >= contrast(settings.accent, "#000000") ? "#ffffff" : "#000000");
  root.style.setProperty("--secondary-ink", contrast(settings.secondary, "#ffffff") >= contrast(settings.secondary, "#000000") ? "#ffffff" : "#000000");
  root.style.setProperty("--secondary-logo-ink", readableLogoAccent(settings.secondary, settings.accent));
  const soft = monthly
    ? (dark ? mixColor(tint, "#24272b", .76) : mixColor(tint, "#ffffff", .6))
    : (dark ? mixColor(settings.support, "#24272b", .72) : mixColor(settings.support, settings.background, .48));
  // Monthly accents are vivid, so their text colors must also stay readable on the tinted selection and banner areas.
  root.style.setProperty("--accent-text", monthly ? readableOn(settings.accent, [canvas, soft]) : readableAccent(settings.accent, canvas));
  root.style.setProperty("--secondary-text", monthly ? readableOn(settings.secondary, [canvas, soft]) : readableAccent(settings.secondary, canvas));
  root.style.setProperty("--accent-soft", soft);
  document.querySelector('meta[name="theme-color"]').content = dark ? "#191b1e" : settings.background;
  if (oldIcons !== settings.icons) { renderTree(); renderHome(); }
}
function appearanceError(message) { $("#appearance-error").textContent = message; $("#appearance-error").classList.toggle("hidden", !message); }
function updateAppearancePreview() {
  applyAppearance(appearanceDraft); appearanceError("");
  const fields = [["accent", "main"], ["secondary", "secondary"], ["support", "support"], ["background", "background"]];
  for (const [property, short] of fields) {
    $("#custom-" + short + "-picker").value = appearanceDraft[property];
    $("#custom-" + short + "-hex").value = appearanceDraft[property];
  }
  document.querySelectorAll(".theme-card").forEach(button => button.setAttribute("aria-pressed", String(button.dataset.theme === appearanceDraft.theme)));
  $("#appearance-status").textContent = appearanceDirty() ? "プレビュー中・まだ保存していません" : "保存済みの設定";
}
async function loadAppearance() {
  if (appearanceLoadFlight) return appearanceLoadFlight;
  appearanceLoadFlight = (async () => {
    try {
      const result = await api("/api/appearance"); appearanceSaved = withMonthlyColors(result); appearanceLoaded = true;
      if (!appearanceDialog.open) applyAppearance(appearanceSaved);
      return true;
    } catch (error) { appearanceError(error.message); return false; }
    finally { appearanceLoadFlight = null; }
  })();
  return appearanceLoadFlight;
}
function fillAppearanceFields() {
  for (const key of ["mode", "font"]) $("#appearance-" + key).value = appearanceDraft[key];
  $(".custom-palette").open = appearanceDraft.theme === "custom";
  const pages = $("#appearance-page"), previous = pages.value; pages.replaceChildren();
  for (const page of state.pages) {
    const option = document.createElement("option"); option.value = page.id;
    const path = [page.name]; let parent = findPage(page.parentId), seen = new Set([page.id]);
    while (parent && !seen.has(parent.id)) { seen.add(parent.id); path.unshift(parent.name); parent = findPage(parent.parentId); }
    option.textContent = path.join(" ＞ "); pages.append(option);
  }
  if (state.pages.some(page => page.id === previous)) pages.value = previous;
  pages.disabled = !state.pages.length; $("#appearance-icon").disabled = !state.pages.length;
  $("#appearance-icon").value = appearanceDecodeIcons(appearanceDraft.icons).get(pages.value) || "auto";
  updateAppearancePreview();
}
async function openAppearance() {
  if (appearanceBusy || appearanceDialog.open || appearanceOpening) return;
  appearanceOpening = true; closeWorkspaceMenu(false);
  $("#appearance-status").textContent = "設定を読み込んでいます…";
  const loaded = await loadAppearance(); appearanceOpening = false;
  appearanceDraft = structuredClone(appearanceSaved); appearanceDialog.showModal();
  $("#appearance-controls").inert = !loaded; $("#save-appearance").disabled = !loaded;
  $("#reset-appearance").disabled = !loaded;
  fillAppearanceFields();
  if (!loaded) appearanceError("設定を読み込めませんでした。アプリの起動を確認してから、設定を閉じてもう一度開いてください。保存済みの設定は変更していません。");
}
function closeAppearance() {
  if (appearanceBusy) return;
  appearanceDialog.close(); appearanceDraft = null; applyAppearance(appearanceSaved); appearanceError("");
  if (compactMenu.matches) $("#topbar-settings").focus();
}
for (const id of ["#settings-button", "#topbar-settings"]) $(id).addEventListener("click", () => void openAppearance());
for (const id of ["#close-appearance", "#cancel-appearance"]) $(id).addEventListener("click", closeAppearance);
appearanceDialog.addEventListener("cancel", event => { event.preventDefault(); closeAppearance(); });
for (const key of ["mode", "font"]) $("#appearance-" + key).addEventListener("change", event => { appearanceDraft[key] = event.target.value; updateAppearancePreview(); });
function customColorChanged(property, value) {
  if (!/^#[0-9a-fA-F]{6}$/.test(value)) return;
  appearanceDraft[property] = value.toLowerCase(); appearanceDraft.theme = "custom";
  $(".custom-palette").open = true; updateAppearancePreview();
}
for (const [property, short] of [["accent", "main"], ["secondary", "secondary"], ["support", "support"], ["background", "background"]]) {
  $("#custom-" + short + "-picker").addEventListener("input", event => customColorChanged(property, event.target.value));
  $("#custom-" + short + "-hex").addEventListener("input", event => customColorChanged(property, event.target.value));
}
$("#appearance-page").addEventListener("change", event => { $("#appearance-icon").value = appearanceDecodeIcons(appearanceDraft.icons).get(event.target.value) || "auto"; });
$("#appearance-icon").addEventListener("change", event => {
  const page = $("#appearance-page").value; if (!page) return;
  const icons = appearanceDecodeIcons(appearanceDraft.icons);
  if (event.target.value === "auto") icons.delete(page); else icons.set(page, event.target.value);
  appearanceDraft.icons = appearanceEncodeIcons(icons); updateAppearancePreview();
});
$("#reset-appearance").addEventListener("click", () => {
  appearanceDraft = { ...APPEARANCE_DEFAULTS, image: appearanceSaved.image, version: appearanceSaved.version }; fillAppearanceFields();
  $("#appearance-status").textContent = "初期設定をプレビュー中です。「保存して適用」で確定します。";
});
$("#appearance-form").addEventListener("submit", async event => {
  event.preventDefault(); if (appearanceBusy || !appearanceLoaded) return;
  appearanceBusy = true; appearanceError(""); $("#appearance-controls").inert = true;
  for (const selector of ["#save-appearance", "#close-appearance", "#cancel-appearance", "#reset-appearance"]) $(selector).disabled = true;
  $("#appearance-status").textContent = "保存中…";
  try {
    const saved = await api("/api/appearance", appearanceDraft);
    appearanceSaved = withMonthlyColors(saved); appearanceBusy = false; closeAppearance(); showToast("表示設定を保存しました。");
  } catch (error) {
    appearanceError(`${error.message || "アプリとの接続を確認してください。"} 選んだ内容は残しています。もう一度「保存して適用」を押せます。`);
    $("#appearance-status").textContent = "保存できませんでした";
  } finally {
    appearanceBusy = false; $("#appearance-controls").inert = false;
    for (const selector of ["#save-appearance", "#close-appearance", "#cancel-appearance", "#reset-appearance"]) $(selector).disabled = false;
  }
});
for (const [groupName, themes] of THEME_GROUPS) {
  const title = document.createElement("p"); title.className = "theme-group-title"; title.textContent = groupName;
  const grid = document.createElement("div"); grid.className = "theme-grid";
  for (const [id, name, english, accent, secondary, support, background] of themes) {
    const button = document.createElement("button"); button.type = "button"; button.className = "theme-card"; button.dataset.theme = id; button.setAttribute("aria-label", `${name}（${english}）`); button.setAttribute("aria-pressed", "false");
    const swatches = document.createElement("span"); swatches.className = "theme-swatches";
    for (const color of [accent, secondary, support, background]) { const chip = document.createElement("i"); chip.style.backgroundColor = color; chip.setAttribute("aria-hidden", "true"); swatches.append(chip); }
    const label = document.createElement("span"); label.className = "theme-card-name"; label.textContent = name;
    const en = document.createElement("small"); en.textContent = english;
    button.append(swatches, label, en);
    button.addEventListener("click", () => {
      Object.assign(appearanceDraft, { theme: id, accent, secondary, support, background });
      $(".custom-palette").open = false; updateAppearancePreview();
    });
    grid.append(button);
  }
  $("#theme-presets").append(title, grid);
}
for (const [key, [label, icon]] of Object.entries(PAGE_ICON_CHOICES)) {
  const option = document.createElement("option"); option.value = key; option.textContent = icon ? icon + " " + label : label; $("#appearance-icon").append(option);
}
function closeWorkspaceMenu(returnFocus = true) {
  document.body.classList.remove("menu-open"); $("#menu-overlay").hidden = true; $("#menu-toggle").setAttribute("aria-expanded", "false");
  $(".sidebar").inert = compactMenu.matches;
  if (returnFocus && compactMenu.matches) $("#menu-toggle").focus();
}
$("#menu-toggle").addEventListener("click", () => {
  if (document.body.classList.contains("menu-open")) { closeWorkspaceMenu(); return; }
  document.body.classList.add("menu-open"); $("#menu-overlay").hidden = false; $("#menu-toggle").setAttribute("aria-expanded", "true");
  $(".sidebar").inert = false; $("#home-button").focus();
});
$("#menu-overlay").addEventListener("click", () => closeWorkspaceMenu());
$(".sidebar").addEventListener("click", event => { if (compactMenu.matches && event.target.closest(".brand,.tree-page-name,#home-button,#trash-button,#guide-button")) closeWorkspaceMenu(false); });
document.addEventListener("keydown", event => {
  if (!document.body.classList.contains("menu-open")) return;
  if (event.key === "Escape") { event.preventDefault(); closeWorkspaceMenu(); }
  if (event.key === "Tab") {
    const controls = [...$(".sidebar").querySelectorAll("a,button,input")].filter(element => !element.disabled && element.getClientRects().length);
    if (event.shiftKey && document.activeElement === controls[0]) { event.preventDefault(); controls.at(-1)?.focus(); }
    else if (!event.shiftKey && document.activeElement === controls.at(-1)) { event.preventDefault(); controls[0]?.focus(); }
  }
});
compactMenu.addEventListener("change", () => closeWorkspaceMenu(false));
darkPreference.addEventListener("change", () => applyAppearance(appearanceDialog.open ? appearanceDraft : appearanceSaved));
window.addEventListener("beforeunload", event => { if (appearanceBusy || appearanceDirty()) { event.preventDefault(); event.returnValue = ""; } });
closeWorkspaceMenu(false);
void loadAppearance();
