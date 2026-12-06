const APPEARANCE_DEFAULTS = { accent: "#49382b", mode: "light", font: "standard", image: "desk", icons: "", version: 0 };
const ACCENT_GROUPS = [
  ["シック・ビジネス系", [["ブラック", "#171717"], ["チャコール", "#363b40"], ["ダークブラウン", "#49382b"], ["ネイビー", "#243b60"], ["モカ", "#88715f"], ["オリーブ", "#6c713c"]]],
  ["上品・ニュアンスカラー", [["ピンクベージュ", "#c8a69f"], ["グレージュ", "#aaa196"], ["くすみピンク", "#b87d91"], ["ラベンダー", "#aaa0c4"], ["セージ", "#97ac96"], ["スモーキーブルー", "#7d99ac"]]],
  ["推しカラー", [["赤", "#c8333c"], ["ピンク", "#e45f9a"], ["オレンジ", "#e17a26"], ["黄色", "#f2cd36"], ["緑", "#2b8757"], ["青", "#2867bf"], ["紫", "#8756b7"], ["水色", "#79c8e4"], ["白", "#ffffff"]]]
];
const PAGE_ICON_CHOICES = { auto: ["自動（標準）", "▤"], none: ["アイコンなし", ""], folder: ["フォルダー", "▤"], work: ["仕事", "▣"], book: ["学習・読書", "▥"], calendar: ["カレンダー", "▦"], check: ["チェック", "☑"], code: ["コード", "⌘"], chart: ["資料", "▧"], star: ["スター", "☆"], leaf: ["植物", "♧"], heart: ["ハート", "♡"] };
const appearanceDialog = $("#appearance-dialog");
let appearanceSaved = { ...APPEARANCE_DEFAULTS }, appearanceDisplayed = appearanceSaved;
let appearanceDraft = null, appearanceLoaded = false, appearanceLoadFlight = null, appearanceBusy = false;
let appearanceFile = null, appearanceBlob = null, appearanceImageLoading = false, appearanceImageGeneration = 0;
let appearanceIcons = new Map(), appearanceAppliedIcons = "", appearanceOpening = false;
const darkPreference = window.matchMedia("(prefers-color-scheme: dark)");
const compactMenu = window.matchMedia("(max-width: 800px)");

function appearanceValue(settings) { return JSON.stringify([settings.accent.toLowerCase(), settings.mode, settings.font, settings.image, settings.icons]); }
function appearanceDirty() { return Boolean(appearanceDraft && (appearanceFile || appearanceValue(appearanceDraft) !== appearanceValue(appearanceSaved))); }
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
function appearanceImageUrl(settings) {
  if (appearanceDialog.open && appearanceBlob && settings === appearanceDraft) return appearanceBlob;
  if (settings.image === "none") return "";
  if (settings.image.startsWith("attachment:")) return "/attachments/" + encodeURIComponent(settings.image.substring(11));
  return "/images/home/" + settings.image + ".svg";
}
function applyAppearance(settings) {
  const oldIcons = appearanceAppliedIcons; appearanceAppliedIcons = settings.icons; appearanceDisplayed = settings;
  appearanceIcons = appearanceDecodeIcons(settings.icons);
  const dark = settings.mode === "dark" || (settings.mode === "system" && darkPreference.matches);
  const root = document.documentElement, background = dark ? "#24272b" : "#ffffff";
  root.dataset.mode = dark ? "dark" : "light"; root.dataset.font = settings.font;
  root.style.setProperty("--accent", settings.accent);
  root.style.setProperty("--accent-ink", contrast(settings.accent, "#ffffff") >= contrast(settings.accent, "#000000") ? "#ffffff" : "#000000");
  root.style.setProperty("--accent-text", readableAccent(settings.accent, background));
  root.style.setProperty("--accent-soft", mixColor(settings.accent, background, dark ? .82 : .90));
  const url = appearanceImageUrl(settings), name = appearanceDialog.open && appearanceBlob && settings === appearanceDraft ? "自分の画像" : ({nature:"自然", flowers:"花", city:"都会", desk:"デスク", none:"画像なし"})[settings.image] || "自分の画像";
  $("#home-banner").hidden = !url;
  for (const selector of ["#home-banner-image", "#appearance-preview-image"]) {
    const image = $(selector); image.hidden = !url;
    if (url && image.getAttribute("src") !== url) image.src = url;
    image.alt = `ホームを飾る画像：${name}`;
  }
  document.querySelector('meta[name="theme-color"]').content = dark ? "#191b1e" : "#f7f6f3";
  if (oldIcons !== settings.icons) { renderTree(); renderHome(); }
}
function appearanceError(message) { $("#appearance-error").textContent = message; $("#appearance-error").classList.toggle("hidden", !message); }
function updateAppearancePreview() {
  applyAppearance(appearanceDraft); appearanceError("");
  $("#appearance-picker").value = appearanceDraft.accent; $("#appearance-hex").value = appearanceDraft.accent;
  document.querySelectorAll(".accent-preset").forEach(button => button.setAttribute("aria-pressed", String(button.dataset.color === appearanceDraft.accent)));
  $("#appearance-status").textContent = appearanceDirty() ? "プレビュー中・まだ保存していません" : "保存済みの設定";
}
async function loadAppearance() {
  if (appearanceLoadFlight) return appearanceLoadFlight;
  appearanceLoadFlight = (async () => {
    try {
      const result = await api("/api/appearance"); appearanceSaved = result; appearanceLoaded = true;
      if (!appearanceDialog.open) applyAppearance(appearanceSaved);
      return true;
    } catch (error) { appearanceError(error.message); return false; }
    finally { appearanceLoadFlight = null; }
  })();
  return appearanceLoadFlight;
}
function clearAppearanceFile() {
  appearanceImageGeneration++; appearanceFile = null; appearanceImageLoading = false;
  if (appearanceBlob) URL.revokeObjectURL(appearanceBlob);
  appearanceBlob = null; $("#appearance-image-file").value = "";
  $("#save-appearance").disabled = !appearanceLoaded || appearanceBusy;
}
function fillAppearanceFields() {
  for (const key of ["mode", "font"]) $("#appearance-" + key).value = appearanceDraft[key];
  $("#appearance-image").value = appearanceDraft.image.startsWith("attachment:") ? "custom" : appearanceDraft.image;
  $("#appearance-image option[value=custom]").hidden = !appearanceDraft.image.startsWith("attachment:");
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
  appearanceDialog.close(); clearAppearanceFile(); appearanceDraft = null; applyAppearance(appearanceSaved); appearanceError("");
  if (compactMenu.matches) $("#topbar-settings").focus();
}
for (const id of ["#settings-button", "#topbar-settings"]) $(id).addEventListener("click", () => void openAppearance());
for (const id of ["#close-appearance", "#cancel-appearance"]) $(id).addEventListener("click", closeAppearance);
appearanceDialog.addEventListener("cancel", event => { event.preventDefault(); closeAppearance(); });
for (const key of ["mode", "font"]) $("#appearance-" + key).addEventListener("change", event => { appearanceDraft[key] = event.target.value; updateAppearancePreview(); });
$("#appearance-picker").addEventListener("input", event => { appearanceDraft.accent = event.target.value.toLowerCase(); updateAppearancePreview(); });
$("#appearance-hex").addEventListener("input", event => {
  if (/^#[0-9a-fA-F]{6}$/.test(event.target.value)) { appearanceDraft.accent = event.target.value.toLowerCase(); updateAppearancePreview(); }
});
$("#appearance-image").addEventListener("change", event => {
  if (event.target.value === "custom") return;
  clearAppearanceFile(); appearanceDraft.image = event.target.value; updateAppearancePreview();
});
$("#appearance-image-file").addEventListener("change", async event => {
  const file = event.target.files[0]; if (!file) return;
  if (file.size > 10 * 1024 * 1024 || !["image/png", "image/jpeg", "image/gif"].includes(file.type)) {
    appearanceError("PNG・JPEG・GIFの画像を10MB以下で選んでください。元の画像を小さく保存して、もう一度選べます。"); event.target.value = ""; return;
  }
  const generation = ++appearanceImageGeneration, url = URL.createObjectURL(file); appearanceImageLoading = true; $("#save-appearance").disabled = true;
  try {
    const image = new Image(); image.src = url; await image.decode();
    if (image.naturalWidth * image.naturalHeight > 40_000_000) throw new Error();
    if (generation !== appearanceImageGeneration || !appearanceDialog.open) { URL.revokeObjectURL(url); return; }
    if (appearanceBlob) URL.revokeObjectURL(appearanceBlob); appearanceBlob = url; appearanceFile = file;
    $("#appearance-image option[value=custom]").hidden = false; $("#appearance-image").value = "custom"; updateAppearancePreview();
  } catch {
    URL.revokeObjectURL(url);
    if (generation === appearanceImageGeneration) appearanceError("画像を表示できません。別のPNG・JPEG・GIF画像を選ぶか、小さく保存してから選び直してください。");
  } finally { if (generation === appearanceImageGeneration) { appearanceImageLoading = false; $("#save-appearance").disabled = !appearanceLoaded; } }
});
$("#appearance-page").addEventListener("change", event => { $("#appearance-icon").value = appearanceDecodeIcons(appearanceDraft.icons).get(event.target.value) || "auto"; });
$("#appearance-icon").addEventListener("change", event => {
  const page = $("#appearance-page").value; if (!page) return;
  const icons = appearanceDecodeIcons(appearanceDraft.icons);
  if (event.target.value === "auto") icons.delete(page); else icons.set(page, event.target.value);
  appearanceDraft.icons = appearanceEncodeIcons(icons); updateAppearancePreview();
});
$("#reset-appearance").addEventListener("click", () => {
  clearAppearanceFile(); appearanceDraft = { ...APPEARANCE_DEFAULTS, version: appearanceSaved.version }; fillAppearanceFields();
  $("#appearance-status").textContent = "初期設定をプレビュー中です。「保存して適用」で確定します。";
});
$("#appearance-form").addEventListener("submit", async event => {
  event.preventDefault(); if (appearanceBusy || !appearanceLoaded || appearanceImageLoading) return;
  appearanceBusy = true; appearanceError(""); $("#appearance-controls").inert = true;
  for (const selector of ["#save-appearance", "#close-appearance", "#cancel-appearance", "#reset-appearance"]) $(selector).disabled = true;
  $("#appearance-status").textContent = "保存中…";
  try {
    if (appearanceFile) {
      const response = await fetch("/api/attachments?name=" + encodeURIComponent(appearanceFile.name), { method: "POST", headers: { "Content-Type": "application/octet-stream" }, body: appearanceFile });
      const result = await response.json(); if (!response.ok) throw new Error(result.error || "画像を保存できません。空き容量を確認して、もう一度保存してください。");
      appearanceDraft.image = "attachment:" + result.id; appearanceFile = null;
    }
    let saved;
    try { saved = await api("/api/appearance", appearanceDraft); }
    catch (error) {
      try { const found = await api("/api/appearance"); if (appearanceValue(found) === appearanceValue(appearanceDraft)) saved = found; } catch { /* The preview and choice remain available for retry. */ }
      if (!saved) throw error;
    }
    appearanceSaved = saved; appearanceBusy = false; closeAppearance(); showToast("表示設定を保存しました。");
  } catch (error) {
    appearanceError(`${error.message || "アプリとの接続を確認してください。"} 選んだ内容は残しています。もう一度「保存して適用」を押せます。`);
    $("#appearance-status").textContent = "保存できませんでした";
  } finally {
    appearanceBusy = false; $("#appearance-controls").inert = false;
    for (const selector of ["#save-appearance", "#close-appearance", "#cancel-appearance", "#reset-appearance"]) $(selector).disabled = false;
  }
});
for (const [label, colors] of ACCENT_GROUPS) {
  const title = document.createElement("p"); title.className = "color-group-title"; title.textContent = label;
  const grid = document.createElement("div"); grid.className = "accent-grid";
  for (const [name, color] of colors) {
    const button = document.createElement("button"); button.type = "button"; button.className = "accent-preset"; button.dataset.color = color; button.setAttribute("aria-label", name); button.setAttribute("aria-pressed", "false");
    const chip = document.createElement("span"); chip.className = "accent-chip"; chip.style.backgroundColor = color; chip.setAttribute("aria-hidden", "true");
    const text = document.createElement("span"); text.textContent = name; button.append(chip, text);
    button.addEventListener("click", () => { appearanceDraft.accent = color; updateAppearancePreview(); }); grid.append(button);
  }
  $("#accent-presets").append(title, grid);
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
$(".sidebar").addEventListener("click", event => { if (compactMenu.matches && event.target.closest(".brand,.tree-page-name,#home-button,#trash-button")) closeWorkspaceMenu(false); });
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
window.addEventListener("beforeunload", event => { if (appearanceBusy || appearanceDirty() || appearanceImageLoading) { event.preventDefault(); event.returnValue = ""; } });
for (const selector of ["#home-banner-image", "#appearance-preview-image"]) $(selector).addEventListener("error", () => {
  if (appearanceDialog.open) appearanceError("選んだ画像を表示できません。保存ファイルを確認するか、別のホーム画像を選んでください。");
  $(selector).hidden = true;
});
closeWorkspaceMenu(false);
void loadAppearance();
