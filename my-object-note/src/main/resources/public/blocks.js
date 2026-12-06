// 下書きは画面移動でも保持する。画像本体はアップロード後も不変にし、ノート保存とは分ける。
let editorBlocks = [];
let editorKey = null;
let editorSessionId = crypto.randomUUID();
let editorBaseline = "";
let activeImageUploads = 0;
let fileUploadQueue = Promise.resolve();
let draggedBlockId = null;
let deletedBlocks = [];
const blockDrafts = new Map();
const blockElement = (selector) => document.querySelector(selector);
const draftKey = () => state.activeNoteId === "draft" ? `draft:${state.activePageId}` : state.activeNoteId;

function syncBlockInputs() {
  for (const row of blockElement("#block-list").children) {
    const block = editorBlocks.find((item) => item.id === row.dataset.blockId);
    if (!block) continue;
    block.heading = row.querySelector(".block-heading").value;
    const content = row.querySelector(".block-content");
    if (content) block.content = content.value;
  }
}

function rememberBlockDraft() {
  if (!editorKey) return;
  syncBlockInputs();
  const draft = { title: blockElement("#note-title").value, blocks: structuredClone(editorBlocks) };
  if (JSON.stringify(draft) === editorBaseline) blockDrafts.delete(editorKey);
  else blockDrafts.set(editorKey, { ...draft, baseline: editorBaseline, deletedBlocks: structuredClone(deletedBlocks) });
  const note = state.notes.find((entry) => entry.id === editorKey);
  blockElement("#editing-status").textContent = blockDrafts.has(editorKey) ? "編集中" : note ? "保存済みのノート" : "新しいノート";
  if (typeof autosaveChanged === "function") autosaveChanged();
}

function closeBlockEditor() { rememberBlockDraft(); editorKey = null; }
function acceptBlockSave() { blockDrafts.delete(editorKey); editorKey = null; deletedBlocks = []; updateBlockUndo(); }

function showBlockEditor(note) {
  rememberBlockDraft();
  if (editorKey !== draftKey()) editorSessionId = crypto.randomUUID();
  editorKey = draftKey();
  const defaults = note?.blocksInitialized ? structuredClone(note.blocks) : [
    { id: "legacy-body", type: "text", heading: "本文", content: note?.body || "", attachmentId: null },
    { id: "legacy-memo", type: "text", heading: "メモ", content: note?.memo || "", attachmentId: null },
    { id: "legacy-reflection", type: "text", heading: "感想・ふりかえり", content: note?.reflection || "", attachmentId: null }
  ];
  const draft = blockDrafts.get(editorKey);
  editorBaseline = draft?.baseline || JSON.stringify({ title: note?.title || "", blocks: defaults });
  editorBlocks = draft ? structuredClone(draft.blocks) : defaults;
  deletedBlocks = structuredClone(draft?.deletedBlocks || []);
  blockElement("#block-undo-status").textContent = "";
  blockElement("#note-title").value = draft ? draft.title : note?.title || "";
  blockElement("#block-error").classList.add("hidden");
  renderBlocks();
}

function blockValues() {
  syncBlockInputs();
  const values = { blockCount: editorBlocks.length };
  editorBlocks.forEach((block, index) => {
    for (const key of ["id", "type", "heading", "content", "attachmentId", "background"]) values[`block.${index}.${key}`] = block[key] || "";
  });
  Object.assign(values, deletedBlockValues(deletedBlocks));
  return values;
}

function deletedBlockValues(deletions) {
  const blocks = [...new Map(deletions.map(({ block }) => [block.id, block])).values()];
  const values = { deletedBlockCount: blocks.length };
  blocks.forEach((block, index) => {
    for (const key of ["id", "type", "heading", "content", "attachmentId", "background"]) values[`deletedBlock.${index}.${key}`] = block[key] || "";
  });
  return values;
}

function blockError(message) {
  const error = blockElement("#block-error");
  error.textContent = message; error.classList.remove("hidden");
}

// Use the body as an anchor without moving any existing row, even in old layouts
// that already have custom items below memo/reflection. Missing anchors are allowed.
function clearBlockError() {
  const error = blockElement("#block-error"); error.textContent = ""; error.classList.add("hidden");
}

function documentFileView(attachmentId, knownFile = null) {
  const container = document.createElement("div"); container.className = "document-attachment";
  const show = (file) => {
    container.replaceChildren();
    const name = document.createElement("p"); name.className = "document-name"; name.textContent = file.name;
    const info = document.createElement("p"); info.className = "block-help";
    const extension = file.name.includes(".") ? file.name.split(".").at(-1).toUpperCase() : "資料";
    info.textContent = `${extension}形式 · ${Math.ceil(file.size / 1024).toLocaleString()} KB`;
    const actions = document.createElement("div"); actions.className = "document-actions";
    if (["application/pdf", "text/plain"].includes(file.mediaType)) {
      const preview = document.createElement("a"); preview.className = "soft-button document-preview";
      preview.textContent = "ブラウザーで見る ↗"; preview.href = `/attachments/${encodeURIComponent(attachmentId)}?view=1`;
      preview.target = "_blank"; preview.rel = "noopener noreferrer"; actions.append(preview);
    }
    const download = document.createElement("a"); download.className = "soft-button document-download";
    download.textContent = "取り出す"; download.href = `/attachments/${encodeURIComponent(attachmentId)}?download=1`;
    download.download = file.name; actions.append(download);
    const help = document.createElement("p"); help.className = "block-help";
    help.textContent = "「取り出す」でコピーを保存し、対応するソフトで開けます。資料の内容はここでは編集しません。";
    container.append(name, info, actions, help);
  };
  if (knownFile) show(knownFile);
  else {
    container.textContent = "資料の情報を読み込んでいます…";
    fetch(`/api/attachments/${encodeURIComponent(attachmentId)}`).then(async (response) => {
      if (!response.ok) throw new Error(); show(await response.json());
    }).catch(() => { container.textContent = "資料の情報を読み込めません。アプリが起動しているか確認し、ノートを開き直してください。"; });
  }
  return container;
}

function newBlockPosition() {
  const start = editorBlocks.findIndex(block => block.id === "legacy-body") + 1;
  const position = editorBlocks.findIndex((block, index) => index >= start && ["legacy-memo", "legacy-reflection"].includes(block.id));
  return position < 0 ? editorBlocks.length : position;
}

function addBlock(type, extra = {}) {
  if (noteSaving) return;
  syncBlockInputs();
  if (editorBlocks.length >= 200) { blockError("項目は200個まで追加できます。"); return; }
  const block = { id: crypto.randomUUID(), type, heading: {text: "文章", image: "画像", url: "リンク", document: "資料", checklist: "チェックリスト"}[type], content: type === "checklist" ? checklistEncode([{ id: crypto.randomUUID(), text: "", done: false }]) : "", attachmentId: null, ...extra };
  editorBlocks.splice(newBlockPosition(), 0, block); clearBlockError(); renderBlocks(); rememberBlockDraft();
  return block;
}

function moveBlock(id, targetId, after) {
  if (noteSaving || id === targetId) return;
  syncBlockInputs();
  const from = editorBlocks.findIndex((block) => block.id === id);
  if (from < 0 || !editorBlocks.some((block) => block.id === targetId)) return;
  const [block] = editorBlocks.splice(from, 1);
  editorBlocks.splice(editorBlocks.findIndex((item) => item.id === targetId) + (after ? 1 : 0), 0, block);
  renderBlocks(); rememberBlockDraft();
}

function renderBlocks() {
  updateBlockUndo();
  const list = blockElement("#block-list");
  const addActions = blockElement("#block-add-actions");
  const additionPosition = newBlockPosition();
  list.replaceChildren();
  for (const [index, block] of editorBlocks.entries()) {
    if (index === additionPosition) list.append(addActions);
    const row = document.createElement("section"); row.className = "note-block"; row.dataset.blockId = block.id;
    applyBlockBackground(row, block.background);
    const toolbar = document.createElement("div"); toolbar.className = "block-toolbar";
    const handle = document.createElement("span"); handle.className = "block-drag-handle"; handle.textContent = "⠿"; handle.draggable = true; handle.title = "ドラッグして並び替え";
    handle.addEventListener("dragstart", (event) => {
      if (noteSaving) { event.preventDefault(); return; }
      draggedBlockId = block.id; event.dataTransfer.effectAllowed = "move";
      event.dataTransfer.setData("application/x-my-object-note-block", block.id); row.classList.add("dragging");
    });
    handle.addEventListener("dragend", () => { draggedBlockId = null; row.classList.remove("dragging"); clearBlockHints(); });
    const heading = document.createElement("input"); heading.className = "block-heading"; heading.value = block.heading; heading.maxLength = 200;
    heading.setAttribute("aria-label", "項目の見出し"); heading.placeholder = "見出し";
    toolbar.append(handle, heading);
    const color = document.createElement("select"); color.className = "block-color"; color.setAttribute("aria-label", "項目の背景色");
    for (const [key, [label]] of Object.entries(BLOCK_COLORS)) { const option = document.createElement("option"); option.value = key; option.textContent = label; color.append(option); }
    color.value = block.background || "";
    color.addEventListener("change", () => { if (color.value) block.background = color.value; else delete block.background; applyBlockBackground(row, color.value); rememberBlockDraft(); });
    toolbar.append(color);
    for (const [label, title, action, disabled] of [
      ["↑", "項目を上へ", () => moveBlock(block.id, editorBlocks[index - 1]?.id, false), index === 0],
      ["↓", "項目を下へ", () => moveBlock(block.id, editorBlocks[index + 1]?.id, true), index === editorBlocks.length - 1],
      ["削除", "削除", () => {
        if (!window.confirm(`「${heading.value || "この項目"}」を削除しますか？ 約1.5秒後に自動保存されるとゴミ箱へ移動します。直後は「元に戻す」で取り消せます。30日間はゴミ箱から復元できます。`)) return;
        syncBlockInputs(); deletedBlocks.push({ token: crypto.randomUUID(), block: structuredClone(block), index: editorBlocks.findIndex((item) => item.id === block.id) });
        editorBlocks = editorBlocks.filter((item) => item.id !== block.id); renderBlocks(); rememberBlockDraft();
        blockElement("#block-undo-status").textContent = "項目を削除しました。保存前なら「元に戻す」、保存後はゴミ箱から復元できます。";
      }, false]
    ]) {
      const button = document.createElement("button"); button.type = "button"; button.className = "block-action"; button.textContent = label;
      button.title = title; button.setAttribute("aria-label", title); button.disabled = disabled || noteSaving;
      button.addEventListener("click", action); toolbar.append(button);
    }
    row.append(toolbar);
    if (block.type === "text" || block.type === "url") {
      const input = document.createElement(block.type === "text" ? "textarea" : "input");
      input.className = "block-content" + (block.id === "legacy-body" ? " body-input" : "");
      if (block.id.startsWith("legacy-")) input.id = "note-" + block.id.substring(7);
      input.value = block.content; input.setAttribute("aria-label", block.heading || "内容");
      if (block.type === "url") { input.type = "url"; input.placeholder = "https://example.com"; }
      else input.placeholder = "自由に文章を書いてください";
      row.append(input);
      if (block.type === "url") {
        const link = document.createElement("a"); link.textContent = "リンクを開く ↗"; link.target = "_blank"; link.rel = "noopener noreferrer";
        const update = () => {
          try { const url = new URL(input.value); if (!["http:", "https:"].includes(url.protocol)) throw new Error(); link.href = url.href; link.classList.remove("hidden"); }
          catch { link.removeAttribute("href"); link.classList.add("hidden"); }
        };
        input.addEventListener("input", update); update(); row.append(link);
      }
    } else if (block.type === "checklist") {
      row.append(checklistView(block.content, content => { block.content = content; rememberBlockDraft(); }));
    } else if (block.type === "document") {
      row.append(documentFileView(block.attachmentId));
    } else if (block.type === "image") {
      const preview = document.createElement("button"); preview.type = "button"; preview.className = "block-image-button"; preview.title = "画像を拡大";
      const image = document.createElement("img"); image.src = `/attachments/${encodeURIComponent(block.attachmentId)}`; image.alt = block.heading || "追加した画像";
      image.addEventListener("error", () => { blockError("画像を表示できません。data/attachments/ のファイルを確認してください。"); });
      preview.append(image);
      preview.addEventListener("click", () => {
        const full = blockElement("#image-preview"); full.src = image.src; full.alt = heading.value || "画像";
        blockElement("#image-preview-dialog").showModal();
      });
      row.append(preview);
    }
    const positionAt = (event) => event.clientY >= row.getBoundingClientRect().top + row.getBoundingClientRect().height / 2;
    row.addEventListener("dragover", (event) => {
      if (!draggedBlockId || noteSaving || draggedBlockId === block.id) return;
      event.preventDefault(); event.dataTransfer.dropEffect = "move"; clearBlockHints();
      row.classList.add(positionAt(event) ? "block-drop-after" : "block-drop-before");
    });
    row.addEventListener("dragleave", (event) => { if (!row.contains(event.relatedTarget)) row.classList.remove("block-drop-before", "block-drop-after"); });
    row.addEventListener("drop", (event) => {
      if (!draggedBlockId) return;
      event.preventDefault(); const id = draggedBlockId; draggedBlockId = null;
      moveBlock(id, block.id, positionAt(event)); clearBlockHints();
    });
    list.append(row);
  }
  if (additionPosition === editorBlocks.length) list.append(addActions);
}

function updateBlockUndo() {
  blockElement("#undo-block-delete").disabled = !deletedBlocks.length || (typeof noteSaving !== "undefined" && noteSaving) || (typeof autoSaveInFlight !== "undefined" && Boolean(autoSaveInFlight));
}

function undoBlockDelete() {
  if (noteSaving || (typeof autoSaveInFlight !== "undefined" && autoSaveInFlight) || !deletedBlocks.length) return;
  if (editorBlocks.length >= 200) { blockError("項目が200個あるため、先に不要な項目を減らしてください。"); return; }
  syncBlockInputs();
  const removed = deletedBlocks.pop(); editorBlocks.splice(Math.min(removed.index, editorBlocks.length), 0, removed.block);
  renderBlocks(); rememberBlockDraft();
  blockElement("#block-undo-status").textContent = "削除した項目を元に戻しました。";
}

function clearBlockHints() {
  document.querySelectorAll(".block-drop-before, .block-drop-after").forEach((row) => row.classList.remove("block-drop-before", "block-drop-after"));
}

function uploadImages(files) { return uploadFiles(files, "image"); }
function uploadDocuments(files) { return uploadFiles(files, "document"); }

function uploadFiles(files, selectedType = null) {
  if (noteSaving || !editorKey || !files.length) return Promise.resolve();
  const key = editorSessionId;
  activeImageUploads++;
  blockElement("#image-upload-status").textContent = "ファイルを追加しています…";
  blockElement('#note-form button[type="submit"]').disabled = true;
  fileUploadQueue = fileUploadQueue.then(async () => {
    let added = 0;
    try {
      for (const file of files) {
        if (editorBlocks.length >= 200) throw new Error("項目は200個までです。別のノートに追加してください。");
        const image = selectedType ? selectedType === "image" : ["image/png", "image/jpeg", "image/gif"].includes(file.type) || /\.(png|jpe?g|gif)$/i.test(file.name);
        const limit = image ? 10 : 25;
        if (file.size > limit * 1024 * 1024) throw new Error(`${image ? "画像" : "資料"}は1ファイル${limit}MBまでです。小さく保存するか、内容を分けてから追加してください。`);
        if (image && selectedType === "image" && !["image/png", "image/jpeg", "image/gif"].includes(file.type) && !/\.(png|jpe?g|gif)$/i.test(file.name))
          throw new Error("この画像形式には対応していません。PNG・JPEG・GIFに変換してから選んでください。");
        let response;
        try {
          response = await fetch(`/api/${image ? "attachments" : "documents"}?name=${encodeURIComponent(file.name || "スクリーンショット.png")}`, {
            method: "POST", headers: { "Content-Type": file.type || "application/octet-stream" }, body: file
          });
        } catch { throw new Error("アプリに接続できません。アプリが起動しているか確認して、もう一度追加してください。"); }
        const result = await response.json().catch(() => { throw new Error("アプリからの応答を確認できません。アプリを再起動してから、もう一度追加してください。"); });
        if (!response.ok) throw new Error(result.error || "ファイルを保存できません。空き容量を確認して、もう一度追加してください。");
        if (editorSessionId !== key) throw new Error("追加先のノートが変わりました。ノートを開き直して、もう一度ファイルを追加してください。");
        addBlock(image ? "image" : "document", { heading: file.name || "スクリーンショット", content: image ? "" : result.name, attachmentId: result.id });
        added++;
      }
      blockElement("#image-upload-status").textContent = "追加しました。まもなく自動保存します。「保存する」でも保存できます。";
    } catch (error) {
      blockError(error.message);
      blockElement("#image-upload-status").textContent = added ? `${added}件は追加できました。追加できた内容は自動保存します。` : "ファイルは追加できませんでした。入力中の内容は残しています。";
    }
  }).finally(() => {
    activeImageUploads--;
    if (!activeImageUploads) { blockElement('#note-form button[type="submit"]').disabled = noteSaving; if (typeof autosaveChanged === 'function') autosaveChanged(); }
  });
  return fileUploadQueue;
}

function editorBusy() {
  if (!noteSaving && !activeImageUploads && !(typeof trashSaving !== "undefined" && trashSaving)) return false;
  showToast("保存・ファイルの追加が終わるまでお待ちください。"); return true;
}

window.addEventListener("DOMContentLoaded", () => {
  const form = blockElement("#note-form");
  blockElement("#undo-block-delete").addEventListener("click", undoBlockDelete);
  form.addEventListener("input", rememberBlockDraft);
  blockElement("#add-checklist-block").addEventListener("click", () => addBlock("checklist"));
  blockElement("#add-text-block").addEventListener("click", () => addBlock("text"));
  blockElement("#add-url-block").addEventListener("click", () => addBlock("url"));
  blockElement("#add-image-block").addEventListener("click", () => blockElement("#image-file-input").click());
  blockElement("#add-document-block").addEventListener("click", () => blockElement("#document-file-input").click());
  blockElement("#document-file-input").addEventListener("change", (event) => { uploadDocuments([...event.target.files]); event.target.value = ""; });
  blockElement("#image-file-input").addEventListener("change", (event) => { uploadImages([...event.target.files]); event.target.value = ""; });
  form.addEventListener("paste", (event) => {
    const images = [...(event.clipboardData?.items || [])].filter((item) => item.kind === "file" && item.type.startsWith("image/"))
      .map((item) => item.getAsFile()).filter(Boolean);
    if (!images.length) return; // 通常の文章の貼り付けはブラウザーに任せる。
    event.preventDefault(); uploadImages(images);
  });
  form.addEventListener("dragover", (event) => {
    if (![...event.dataTransfer.types].includes("Files")) return;
    event.preventDefault(); event.dataTransfer.dropEffect = "copy"; form.classList.add("image-drop-active");
  });
  form.addEventListener("dragleave", (event) => { if (!form.contains(event.relatedTarget)) form.classList.remove("image-drop-active"); });
  form.addEventListener("drop", (event) => {
    form.classList.remove("image-drop-active");
    if (!event.dataTransfer.files.length) return;
    event.preventDefault(); uploadFiles([...event.dataTransfer.files]);
  });
  // 項目のIDや外部ファイルが編集欄へ文字として入るのを防ぐ。
  document.addEventListener("dragover", (event) => {
    if (draggedBlockId && !event.defaultPrevented) { event.preventDefault(); event.dataTransfer.dropEffect = "none"; clearBlockHints(); }
    if ([...event.dataTransfer.types].includes("Files")) event.preventDefault();
  });
  document.addEventListener("drop", (event) => {
    if (draggedBlockId) { event.preventDefault(); draggedBlockId = null; clearBlockHints(); }
    if (event.dataTransfer.files.length) event.preventDefault();
  });
  blockElement("#close-image-preview").addEventListener("click", () => blockElement("#image-preview-dialog").close());
  window.addEventListener("beforeunload", (event) => {
    rememberBlockDraft();
    if (blockDrafts.size || editorIsDirty() || noteSaving || activeImageUploads || autoSaveInFlight || navigationPromise) { event.preventDefault(); event.returnValue = ""; }
  });
});
