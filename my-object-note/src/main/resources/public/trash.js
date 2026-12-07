let trashEntries = [];
let trashBytes = 0;
let trashLoaded = false;
let trashSaving = false;
let restoringTrashId = null;
let permanentTrashId = null;

function pageDraftsForTrash(pageIds) {
  rememberBlockDraft();
  const values = {}; let count = 0;
  for (const note of state.notes) {
    const draft = blockDrafts.get(note.id);
    if (!draft || !pageIds.has(note.pageId)) continue;
    const prefix = `draft.${count++}.`;
    const legacy = (name) => draft.blocks.find((block) => block.id === `legacy-${name}`)?.content || "";
    const fields = { id: note.id, title: draft.title, body: legacy("body"), memo: legacy("memo"), reflection: legacy("reflection"), blockCount: draft.blocks.length };
    draft.blocks.forEach((block, index) => { for (const field of ["id", "type", "heading", "content", "attachmentId", "background"]) fields[`block.${index}.${field}`] = block[field] || ""; });
    for (const [key, value] of Object.entries(fields)) values[prefix + key] = value;
  }
  return { ...values, draftCount: count };
}

function sizeLabel(bytes) {
  if (bytes < 1024) return `${bytes.toLocaleString()} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
}

function trashError(message) { $("#trash-error").textContent = message; $("#trash-error").classList.remove("hidden"); }

async function refreshTrash() {
  const result = await api("/api/trash");
  trashEntries = result.entries; trashBytes = result.bytes; trashLoaded = true;
  if (state.trashOpen) {
    renderTrashEntries();
    $("#trash-notice").textContent = result.notice || "";
  }
}

function openTrash() {
  return navigateEditor(async () => {
  closeBlockEditor(); state.manualOpen = false; state.activePageId = null; state.activeNoteId = null; state.trashOpen = true;
  trashLoaded = false; $("#trash-error").classList.add("hidden"); $("#trash-notice").textContent = ""; render();
  window.scrollTo({ top: 0, behavior: "smooth" });
  try { await refreshTrash(); } catch (error) { if (state.trashOpen) trashError(error.message); }
  });
}

function trashElement(tag, className, text) {
  const element = document.createElement(tag);
  if (className) element.className = className;
  if (text !== undefined) element.textContent = text;
  return element;
}

function trashBlocks(note) {
  if (note.blocksInitialized) return note.blocks;
  return [
    { type: "text", heading: "本文", content: note.body },
    { type: "text", heading: "メモ", content: note.memo },
    { type: "text", heading: "感想・ふりかえり", content: note.reflection }
  ];
}

function trashEntryType(entry) {
  if (entry.type !== "block") return entry.type;
  const type = entry.notes[0].blocks[0].type;
  return ["text", "image", "url", "checklist"].includes(type) ? type : "document";
}

function trashSearchText(entry) {
  const words = [entry.name, entry.kindLabel, entry.location, ...entry.pages.map(page => page.name)];
  for (const note of entry.notes) {
    words.push(note.title);
    for (const block of trashBlocks(note)) words.push(block.heading, block.type === "checklist" ? checklistDecode(block.content).map(item => item.text).join(" ") : block.content);
  }
  for (const file of entry.attachments) words.push(file.name, file.mediaType);
  return words.join(" ").normalize("NFKC").toLocaleLowerCase("ja");
}

function trashImage(block) {
  const button = trashElement("button", "trash-image-button"); button.type = "button"; button.title = "画像を拡大";
  const image = document.createElement("img");
  image.src = `/attachments/${encodeURIComponent(block.attachmentId)}`;
  image.alt = block.heading || "削除した画像"; image.loading = "lazy";
  button.append(image);
  image.addEventListener("error", () => {
    image.remove(); button.disabled = true;
    button.append(trashElement("span", "trash-help", "画像を表示できません。保存ファイルを確認してください。"));
  }, { once: true });
  button.addEventListener("click", () => {
    const full = $("#image-preview"); full.src = image.src; full.alt = image.alt;
    $("#image-preview-dialog").showModal();
  });
  return button;
}

function trashBlockPreview(block, entry) {
  const section = trashElement("section", "trash-block-preview");
  applyBlockBackground(section, block.background);
  section.append(trashElement("h4", "", block.heading || ({ text: "文章", image: "画像", url: "リンク", checklist: "チェックリスト" }[block.type] || "資料")));
  if (block.type === "image") section.append(trashImage(block));
  else if (block.type === "url") {
    const address = trashElement("p", "trash-full-text", block.content || "アドレス未登録");
    try {
      const url = new URL(block.content);
      if (["http:", "https:"].includes(url.protocol)) {
        const link = trashElement("a", "", block.content);
        link.href = url.href; link.target = "_blank"; link.rel = "noopener noreferrer";
        address.replaceChildren(link);
      }
    } catch { /* Stored text remains visible even for an unsupported address. */ }
    section.append(address);
  } else if (block.type === "checklist") {
    section.append(checklistView(block.content));
  } else if (block.type === "document") {
    const file = entry.attachments.find(file => file.id === block.attachmentId);
    if (file) section.append(documentFileView(block.attachmentId, file));
    else section.append(trashElement("p", "trash-help", "資料の保存情報がありません。保存フォルダーとバックアップを確認してください。"));
  } else {
    section.append(trashElement("p", "trash-full-text", block.content || (block.type === "text" ? "（文章はありません）" : "この形式の本文プレビューにはまだ対応していません。")));
  }
  const file = entry.attachments.find(file => file.id === block.attachmentId);
  if (file && block.type !== "document") {
    const format = file.name.includes(".") ? file.name.split(".").at(-1).toUpperCase() + "形式" : "添付ファイル";
    section.append(trashElement("p", "trash-help", `${file.name} · ${format} · ${sizeLabel(file.size)}`));
  }
  return section;
}

function trashNotePreview(note, entry) {
  const section = trashElement("section", "trash-note-preview");
  section.append(trashElement("h3", "", `ノート：${note.title}`));
  const blocks = trashBlocks(note);
  for (const block of blocks) section.append(trashBlockPreview(block, entry));
  if (!blocks.length) section.append(trashElement("p", "trash-help", "項目はありません。"));
  return section;
}

function trashContents(entry) {
  const contents = trashElement("div", "trash-contents");
  if (entry.type === "block") contents.append(trashBlockPreview(entry.notes[0].blocks[0], entry));
  else if (entry.type === "note") contents.append(trashNotePreview(entry.notes[0], entry));
  else {
    const queue = [{ id: entry.rootId, path: [] }]; const seen = new Set();
    while (queue.length) {
      const item = queue.shift(); if (seen.has(item.id)) continue;
      seen.add(item.id);
      const page = entry.pages.find(page => page.id === item.id); if (!page) continue;
      const path = [...item.path, page.name];
      const section = trashElement("section", "trash-page-preview");
      section.append(trashElement("h3", "", `ページ：${path.join(" ＞ ")}`));
      const notes = entry.notes.filter(note => note.pageId === page.id);
      for (const note of notes) section.append(trashNotePreview(note, entry));
      if (!notes.length) section.append(trashElement("p", "trash-help", "このページにノートはありません。"));
      contents.append(section);
      for (const child of entry.pages.filter(child => child.parentId === page.id)) queue.push({ id: child.id, path });
    }
  }
  return contents;
}

function trashCardPreview(entry) {
  const preview = trashElement("div", "trash-card-preview");
  const blocks = entry.notes.flatMap(trashBlocks);
  const text = blocks.find(block => block.type === "text" && block.content.trim());
  if (text) {
    const characters = Array.from(text.content);
    preview.append(trashElement("p", "trash-excerpt", characters.slice(0, 140).join("") + (characters.length > 140 ? "…" : "")));
  }
  const links = blocks.filter(block => block.type === "url");
  for (const link of links.slice(0, 2)) preview.append(trashBlockPreview(link, entry));
  for (const document of blocks.filter(block => block.type === "document").slice(0, 3)) preview.append(trashBlockPreview(document, entry));
  for (const checklist of blocks.filter(block => block.type === "checklist").slice(0, 2)) preview.append(trashBlockPreview(checklist, entry));
  const images = blocks.filter(block => block.type === "image");
  if (images.length) {
    const thumbnails = trashElement("div", "trash-thumbnails");
    for (const image of images.slice(0, 3)) thumbnails.append(trashImage(image));
    preview.append(thumbnails);
  }
  if (entry.type === "page") preview.append(trashElement("p", "trash-help", `含まれるページ：${entry.pages.map(page => page.name).join("、")}`));
  const details = trashElement("details", "trash-details");
  details.append(trashElement("summary", "", "内容を確認（全文・すべての項目／閲覧のみ）"));
  details.addEventListener("toggle", () => {
    if (details.open && !details.querySelector(".trash-contents")) details.append(trashContents(entry));
  });
  preview.append(details);
  return preview;
}

function renderTrashEntries() {
  const list = $("#trash-list"); list.replaceChildren();
  $("#empty-trash-button").disabled = trashSaving || !trashLoaded || !trashEntries.length;
  $("#trash-capacity").textContent = trashLoaded ? `使用容量：${sizeLabel(trashBytes)}（文章と添付ファイルの合計・共有画像の重複を除く）` : "ゴミ箱を読み込んでいます…";
  if (!trashLoaded) return;
  const query = $("#trash-search").value.normalize("NFKC").toLocaleLowerCase("ja").trim().split(/\s+/).filter(Boolean);
  const type = $("#trash-type-filter").value;
  const matches = trashEntries.filter(entry => (type === "all" || trashEntryType(entry) === type) && query.every(word => trashSearchText(entry).includes(word)));
  const direction = $("#trash-sort").value === "oldest" ? 1 : -1;
  matches.sort((a, b) => direction * (a.deletedAt - b.deletedAt) || direction * (trashEntries.indexOf(a) - trashEntries.indexOf(b)));
  $("#trash-result-count").textContent = `表示 ${matches.length}件 ／ 全 ${trashEntries.length}件`;
  if (!trashEntries.length) { const empty = document.createElement("p"); empty.className = "trash-help"; empty.textContent = "ゴミ箱は空です。"; list.append(empty); }
  else if (!matches.length) list.append(trashElement("p", "trash-help", "条件に合う項目がありません。検索する言葉や種類を変えてください。"));
  for (const entry of matches) {
    const card = document.createElement("article"); card.className = "trash-entry"; card.dataset.trashId = entry.id;
    const title = document.createElement("h2"); title.textContent = `${entry.kindLabel}：${entry.name}`;
    const info = document.createElement("p"); info.className = "trash-help";
    const date = new Intl.DateTimeFormat("ja-JP", { year: "numeric", month: "numeric", day: "numeric" }).format(new Date(entry.deletedAt));
    info.textContent = `${date} に削除 · 完全削除まであと${entry.remainingDays}日 · ${sizeLabel(entry.bytes)}${entry.type === "block" ? " · 個別項目" : ` · ページ${entry.pageCount}件／ノート${entry.noteCount}件`}`;
    const actions = document.createElement("div"); actions.className = "trash-actions";
    const restore = document.createElement("button"); restore.type = "button"; restore.className = "soft-button"; restore.textContent = "復元する";
    restore.disabled = trashSaving; restore.addEventListener("click", () => openTrashRestore(entry));
    const remove = document.createElement("button"); remove.type = "button"; remove.className = "delete-note-button"; remove.textContent = "完全に削除…";
    remove.disabled = trashSaving; remove.addEventListener("click", () => confirmPermanentDelete(entry));
    const location = trashElement("p", "trash-location", `元の場所：${entry.location}`);
    actions.append(restore, remove); card.append(title, location, info, trashCardPreview(entry), actions); list.append(card);
  }
}

function openTrashRestore(entry) {
  if (trashSaving) return;
  restoringTrashId = entry.id;
  $("#restore-trash-error").classList.add("hidden");
  $("#restore-trash-description").textContent = entry.canRestoreOriginal ? `「${entry.name}」を元の場所へ戻します。復元先を変更することもできます。` : `「${entry.name}」の元の${entry.type === "block" ? "ノート" : "所属ページ"}がありません。復元先を選んでください。`;
  const select = $("#restore-trash-destination"); select.replaceChildren(); select.required = !entry.canRestoreOriginal;
  const option = (value, label) => { const item = document.createElement("option"); item.value = value; item.textContent = label; select.append(item); return item; };
  const original = option("", entry.canRestoreOriginal ? "元の場所へ復元" : "復元先を選んでください"); original.disabled = !entry.canRestoreOriginal;
  if (entry.type === "page") option("@root", "マイページの一番上の階層");
  if (entry.type === "block") {
    for (const note of state.notes) option(note.id, `${findPage(note.pageId)?.name || "ページ"} / ${note.title}`);
  } else for (const page of state.pages) {
    const names = [page.name]; let parent = findPage(page.parentId);
    while (parent) { names.unshift(parent.name); parent = findPage(parent.parentId); }
    option(page.id, names.join(" / "));
  }
  select.value = "";
  $("#restore-trash-dialog").showModal();
}

function confirmPermanentDelete(entry = null) {
  if (trashSaving || (!entry && !trashEntries.length)) return;
  permanentTrashId = entry?.id || null;
  $("#permanent-delete-error").classList.add("hidden");
  $("#permanent-delete-description").textContent = entry
    ? entry.type === "block" ? `「${entry.name}」（${entry.kindLabel}）を、30日を待たずに完全に削除します。` : `「${entry.name}」と、それに含まれるページ${entry.pageCount}件・ノート${entry.noteCount}件を、30日を待たずに完全に削除します。`
    : `ゴミ箱の${trashEntries.length}項目と、その中のすべての子ページ・ノート・不要になった添付ファイルを完全に削除します。`;
  $("#permanent-delete-dialog").showModal(); $("#cancel-permanent-delete").focus();
}

function setTrashSaving(saving) {
  trashSaving = saving;
  document.querySelectorAll("#restore-trash-dialog button, #restore-trash-dialog select, #permanent-delete-dialog button").forEach((element) => { element.disabled = saving; });
  renderTrashEntries();
}

$("#trash-button").addEventListener("click", openTrash);
$("#trash-search").addEventListener("input", renderTrashEntries);
$("#trash-type-filter").addEventListener("change", renderTrashEntries);
$("#trash-sort").addEventListener("change", renderTrashEntries);
$("#empty-trash-button").addEventListener("click", () => confirmPermanentDelete());
$("#cancel-restore-trash").addEventListener("click", () => { if (!trashSaving) $("#restore-trash-dialog").close(); });
$("#cancel-permanent-delete").addEventListener("click", () => { if (!trashSaving) $("#permanent-delete-dialog").close(); });
for (const selector of ["#restore-trash-dialog", "#permanent-delete-dialog"]) $(selector).addEventListener("cancel", (event) => { if (trashSaving) event.preventDefault(); });
document.addEventListener("keydown", (event) => {
  if (trashSaving && event.key === "Escape" && ($("#restore-trash-dialog").open || $("#permanent-delete-dialog").open)) event.preventDefault();
}, true);

$("#restore-trash-form").addEventListener("submit", async (event) => {
  event.preventDefault(); if (trashSaving) return;
  const entry = trashEntries.find((item) => item.id === restoringTrashId);
  const destination = $("#restore-trash-destination").value || entry?.originalParentId;
  if (entry?.type === "block" && blockDrafts.has(destination)) {
    $("#restore-trash-error").textContent = "復元先のノートに未保存の変更があります。先にノートを保存してから復元してください。入力中の内容は残しています。";
    $("#restore-trash-error").classList.remove("hidden"); return;
  }
  setTrashSaving(true);
  try {
    const result = await api("/api/trash/restore", { id: restoringTrashId, destination: $("#restore-trash-destination").value });
    state.pages = result.pages; state.notes = result.notes;
    $("#restore-trash-dialog").close();
    // 復元済みの状態を確定してから再読み込みする。再読み込みだけの失敗でも再送信しない。
    trashEntries = trashEntries.filter((entry) => entry.id !== restoringTrashId);
    render(); showToast("元の内容と画像を復元しました。");
    try { await refreshTrash(); } catch (error) { trashError("復元は完了しました。容量表示を更新できないため、ゴミ箱を開き直してください。"); }
  } catch (error) { $("#restore-trash-error").textContent = error.message; $("#restore-trash-error").classList.remove("hidden"); }
  finally { setTrashSaving(false); }
});

$("#permanent-delete-form").addEventListener("submit", async (event) => {
  event.preventDefault(); if (trashSaving) return;
  setTrashSaving(true);
  try {
    await api(permanentTrashId ? "/api/trash/delete" : "/api/trash/empty", permanentTrashId ? { id: permanentTrashId, confirm: "permanent" } : { confirm: "empty" });
    const removed = trashEntries.filter((entry) => !permanentTrashId || entry.id === permanentTrashId);
    for (const entry of removed) {
      for (const id of entry.noteIds) blockDrafts.delete(id);
      for (const id of entry.pageIds) blockDrafts.delete(`draft:${id}`);
    }
    trashEntries = trashEntries.filter((entry) => permanentTrashId && entry.id !== permanentTrashId);
    $("#permanent-delete-dialog").close(); showToast("完全に削除しました。");
    try { await refreshTrash(); } catch (error) { trashError("完全削除は完了しました。容量表示を更新できないため、ゴミ箱を開き直してください。"); }
  } catch (error) { $("#permanent-delete-error").textContent = error.message; $("#permanent-delete-error").classList.remove("hidden"); }
  finally { setTrashSaving(false); }
});
