const state = { pages: [], notes: [], activePageId: null, activeNoteId: null, expanded: new Set(), query: "", trashOpen: false, manualOpen: false };
const $ = (selector) => document.querySelector(selector);
const pageTree = $("#page-tree");
const homeView = $("#home-view");
const pageView = $("#page-view");
const noteForm = $("#note-form");
const editorEmpty = $("#editor-empty");
const moveNoteDialog = $("#move-note-dialog");
let noteSaving = false;
let pageSaving = false;
let draggedPageId = null;
let draggedNote = null;
let noteOrderSaving = false;
let toastTimer;

async function api(path, values = null) {
  const options = values === null ? {} : {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded;charset=UTF-8" },
    body: new URLSearchParams(values)
  };
  let response, result;
  try { response = await fetch(path, options); result = await response.json(); }
  catch { const error = new Error("アプリとの接続を確認できません。アプリが起動しているか確認し、もう一度保存してください。"); error.status = 0; throw error; }
  if (!response.ok) { const error = new Error(result.error || "保存できませんでした。入力内容を残して、もう一度お試しください。"); error.status = response.status; throw error; }
  return result;
}

function showToast(message) {
  const toast = $("#toast");
  toast.textContent = message;
  toast.classList.add("show");
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => toast.classList.remove("show"), 2600);
}

function findPage(id) { return state.pages.find((page) => page.id === id); }
function notesForPage(id) { return state.notes.filter((note) => note.pageId === id); }
function childPages(parentId) { return state.pages.filter((page) => (page.parentId || null) === parentId); }
function filtered(value) { return !state.query || value.toLocaleLowerCase().includes(state.query.toLocaleLowerCase()); }
function pageIcon(name, id) {
  return typeof customizedPageIcon === "function" ? customizedPageIcon(id) : "▤";
}
function formatDate(timestamp) {
  return new Intl.DateTimeFormat("ja-JP", { month: "short", day: "numeric" }).format(new Date(timestamp));
}
function noteExcerpt(note) {
  const source = note.body || note.memo || note.reflection
    || note.blocks?.find((block) => (block.type === "text" || block.type === "url") && block.content)?.content
    || (note.blocks?.some((block) => block.type === "image") ? "画像のあるノート" : "まだ本文はありません");
  return source.replace(/\s+/g, " ").slice(0, 42);
}

function renderTree() {
  pageTree.replaceChildren();
  const build = (parentId, depth = 0) => {
    const container = document.createDocumentFragment();
    for (const page of childPages(parentId)) {
      if (!filtered(page.name) && !state.pages.some((child) => child.parentId === page.id && filtered(child.name))) continue;
      const hasChildren = childPages(page.id).length > 0;
      const item = document.createElement("div");
      item.className = "tree-item";
      const row = document.createElement("div");
      row.className = `tree-row${state.activePageId === page.id ? " selected" : ""}`;
      row.style.paddingLeft = `${depth * 4}px`;
      row.dataset.pageId = page.id;
      row.draggable = true;
      attachPageDrag(row, page);
      const expand = document.createElement("button");
      expand.className = "tree-expand";
      expand.type = "button";
      expand.textContent = hasChildren ? (state.expanded.has(page.id) ? "▾" : "›") : "";
      expand.setAttribute("aria-label", state.expanded.has(page.id) ? "子ページを閉じる" : "子ページを開く");
      expand.addEventListener("click", (event) => { event.stopPropagation(); state.expanded.has(page.id) ? state.expanded.delete(page.id) : state.expanded.add(page.id); renderTree(); });
      const open = document.createElement("button");
      open.className = "tree-page-name";
      open.type = "button";
      const icon = document.createElement("span"); icon.className = "page-emoji"; icon.textContent = pageIcon(page.name, page.id);
      const label = document.createElement("span"); label.textContent = page.name;
      open.append(icon, label);
      open.addEventListener("click", () => openPage(page.id));
      const actions = document.createElement("span"); actions.className = "tree-actions";
      actions.append(
        treeAction("＋", "子ページを追加", () => createPage(page.id)),
        treeAction("✎", "名前を変更", () => renamePage(page)),
        treeAction("削除", "削除", () => removePage(page))
      );
      row.append(expand, open, actions);
      item.append(row);
      if (hasChildren && state.expanded.has(page.id)) {
        const children = document.createElement("div"); children.className = "tree-children"; children.append(build(page.id, depth + 1)); item.append(children);
      }
      container.append(item);
    }
    return container;
  };
  pageTree.append(build(null));
  $("#home-button").classList.toggle("active", state.activePageId === null);
}

function treeAction(symbol, label, action) {
  const button = document.createElement("button");
  button.type = "button"; button.className = "tree-action"; button.textContent = symbol; button.title = label; button.setAttribute("aria-label", label);
  button.addEventListener("click", (event) => { event.stopPropagation(); action(); });
  return button;
}

function clearPageDropHints() {
  pageTree.querySelectorAll(".drop-before, .drop-after").forEach((row) => row.classList.remove("drop-before", "drop-after"));
}

function attachPageDrag(row, page) {
  const canDrop = () => !pageSaving && draggedPageId && draggedPageId !== page.id
    && findPage(draggedPageId)?.parentId === page.parentId;
  const positionAt = (event) => event.clientY < row.getBoundingClientRect().top + row.getBoundingClientRect().height / 2 ? "before" : "after";
  row.addEventListener("dragstart", (event) => {
    if (pageSaving || event.target.closest(".tree-actions, .tree-expand")) { event.preventDefault(); return; }
    draggedPageId = page.id;
    event.dataTransfer.effectAllowed = "move";
    event.dataTransfer.setData("text/plain", page.id);
    row.classList.add("dragging");
  });
  row.addEventListener("dragover", (event) => {
    clearPageDropHints();
    if (!canDrop()) return;
    event.preventDefault();
    event.dataTransfer.dropEffect = "move";
    row.classList.add(`drop-${positionAt(event)}`);
  });
  row.addEventListener("dragleave", (event) => {
    if (!row.contains(event.relatedTarget)) row.classList.remove("drop-before", "drop-after");
  });
  row.addEventListener("drop", async (event) => {
    if (!canDrop()) return;
    event.preventDefault();
    const id = draggedPageId;
    const position = positionAt(event);
    draggedPageId = null; clearPageDropHints();
    pageSaving = true;
    try {
      const result = await api("/api/pages/reorder", { id, targetId: page.id, position });
      state.pages = result.pages;
      // 編集欄は描き直さず、未保存の入力や選択中のノートをそのまま保つ。
      renderTree(); renderHome();
      showToast("ページの順番を保存しました。");
    } catch (error) { showToast(error.message); }
    finally { pageSaving = false; row.classList.remove("dragging"); }
  });
  row.addEventListener("dragend", () => { draggedPageId = null; row.classList.remove("dragging"); clearPageDropHints(); });
}

// ページを編集欄などへ落としても、ドラッグ用のIDが文章に挿入されないようにする。
document.addEventListener("dragover", (event) => {
  if (draggedNote && !event.defaultPrevented) {
    event.preventDefault(); event.dataTransfer.dropEffect = "none"; clearNoteDropHints();
  }
  if (draggedPageId && !event.defaultPrevented) {
    event.preventDefault(); event.dataTransfer.dropEffect = "none"; clearPageDropHints();
  }
});
document.addEventListener("drop", (event) => {
  if (draggedNote) { event.preventDefault(); draggedNote = null; clearNoteDropHints(); }
  if (draggedPageId) { event.preventDefault(); draggedPageId = null; clearPageDropHints(); }
});

function renderHome() {
  const homePages = $("#home-pages");
  homePages.replaceChildren();
  const visiblePages = state.pages.filter((page) => !page.parentId && filtered(page.name));
  if (!visiblePages.length) {
    const empty = document.createElement("p"); empty.className = "note-list-empty"; empty.textContent = "ページはまだありません。右上の「新しいページ」から作成できます。"; homePages.append(empty);
  }
  for (const page of visiblePages) {
    const card = document.createElement("button"); card.type = "button"; card.className = "home-page-card";
    const icon = document.createElement("span"); icon.className = "home-page-icon"; icon.textContent = pageIcon(page.name, page.id);
    const copy = document.createElement("span"); copy.className = "home-page-copy";
    const title = document.createElement("strong"); title.textContent = page.name;
    const count = document.createElement("small"); count.textContent = `${notesForPage(page.id).length} 件のノート`;
    copy.append(title, count);
    const arrow = document.createElement("span"); arrow.className = "card-arrow"; arrow.textContent = "↗";
    card.append(icon, copy, arrow); card.addEventListener("click", () => openPage(page.id)); homePages.append(card);
  }
  const recent = $("#recent-notes"); recent.replaceChildren();
  const matching = state.notes.filter((note) => filtered(note.title) || filtered(findPage(note.pageId)?.name || ""));
  const recentNotes = matching.sort((a, b) => b.updatedAt - a.updatedAt).slice(0, 4);
  $("#recent-count").textContent = `${matching.length} 件`;
  if (!recentNotes.length) {
    const empty = document.createElement("p"); empty.className = "note-list-empty"; empty.textContent = state.query ? "検索結果はありません。" : "ノートはまだありません。ページを開いて最初のノートを書いてみましょう。"; recent.append(empty);
  }
  for (const note of recentNotes) {
    const button = document.createElement("button"); button.type = "button"; button.className = "recent-note";
    const icon = document.createElement("span"); icon.className = "recent-note-icon"; icon.textContent = "✎";
    const copy = document.createElement("span"); copy.className = "recent-note-copy";
    const title = document.createElement("strong"); title.textContent = note.title;
    const meta = document.createElement("small"); meta.textContent = `${findPage(note.pageId)?.name || "ページ"}　·　${formatDate(note.updatedAt)}`;
    copy.append(title, meta);
    const arrow = document.createElement("span"); arrow.className = "recent-note-arrow"; arrow.textContent = "↗";
    button.append(icon, copy, arrow);
    button.addEventListener("click", () => openPage(note.pageId, note.id));
    recent.append(button);
  }
}

function renderPage() {
  const page = findPage(state.activePageId);
  if (!page) { goHome(); return; }
  const ancestors = [];
  let current = page;
  while (current) { ancestors.unshift(current.name); current = current.parentId ? findPage(current.parentId) : null; }
  const crumbs = $("#breadcrumbs"); crumbs.replaceChildren();
  const root = document.createElement("span"); root.textContent = "わたしの場所";
  const divider = document.createElement("span"); divider.className = "crumb-separator"; divider.textContent = "/";
  const leaf = document.createElement("strong"); leaf.textContent = ancestors.join(" / ");
  crumbs.append(root, divider, leaf);
  $("#page-title").textContent = page.name;
  $("#page-subtitle").textContent = `${notesForPage(page.id).length} 件のノート · このページに書いたことがここに集まります。`;
  const notes = notesForPage(page.id).filter((note) => filtered(note.title) || filtered(noteExcerpt(note)));
  $("#note-count").textContent = `${notes.length}`;
  const list = $("#note-list"); list.replaceChildren();
  if (!notes.length) {
    const empty = document.createElement("div"); empty.className = "note-list-empty"; empty.textContent = state.query ? "検索結果はありません。" : "ノートはまだありません。\n右上のボタンから追加できます。"; list.append(empty);
  }
  for (const note of notes) {
    const button = document.createElement("button"); button.type = "button"; button.className = `note-list-item${state.activeNoteId === note.id ? " selected" : ""}`;
    button.dataset.noteId = note.id;
    const handle = document.createElement("span"); handle.className = "note-drag-handle"; handle.textContent = "⠿";
    handle.draggable = true; handle.title = "ドラッグして並び替え"; handle.setAttribute("aria-label", "ドラッグして並び替え");
    handle.addEventListener("click", (event) => event.stopPropagation());
    attachNoteDrag(button, handle, note);
    const title = document.createElement("strong"); title.textContent = note.title;
    const date = document.createElement("small"); date.textContent = `${formatDate(note.updatedAt)}　·　${noteExcerpt(note)}`;
    button.append(handle, title, date); button.addEventListener("click", () => selectNote(note.id)); list.append(button);
  }
}

function clearNoteDropHints() {
  $("#note-list").querySelectorAll(".drop-before, .drop-after").forEach((row) => row.classList.remove("drop-before", "drop-after"));
}

function attachNoteDrag(row, handle, note) {
  const canDrop = () => !noteOrderSaving && !noteSaving && draggedNote
    && draggedNote.id !== note.id && draggedNote.pageId === note.pageId && state.activePageId === note.pageId;
  const positionAt = (event) => event.clientY < row.getBoundingClientRect().top + row.getBoundingClientRect().height / 2 ? "before" : "after";
  handle.addEventListener("dragstart", (event) => {
    if (noteSaving || noteOrderSaving || pageSaving) { event.preventDefault(); return; }
    draggedNote = { id: note.id, pageId: note.pageId };
    event.dataTransfer.effectAllowed = "move";
    event.dataTransfer.setData("text/plain", note.id);
    row.classList.add("dragging");
  });
  row.addEventListener("dragover", (event) => {
    clearNoteDropHints();
    if (!canDrop()) return;
    event.preventDefault(); event.dataTransfer.dropEffect = "move";
    row.classList.add(`drop-${positionAt(event)}`);
  });
  row.addEventListener("dragleave", (event) => {
    if (!row.contains(event.relatedTarget)) row.classList.remove("drop-before", "drop-after");
  });
  row.addEventListener("drop", async (event) => {
    if (!canDrop()) return;
    event.preventDefault();
    const id = draggedNote.id, position = positionAt(event);
    draggedNote = null; clearNoteDropHints();
    noteOrderSaving = true;
    try {
      const result = await api("/api/notes/reorder", { id, targetId: note.id, position });
      // 順序だけを反映し、通信中の内容変更や編集中の文章は上書きしない。
      const ranks = new Map(result.notes.map((entry, index) => [entry.id, index]));
      state.notes.sort((a, b) => (ranks.get(a.id) ?? Infinity) - (ranks.get(b.id) ?? Infinity));
      if (state.activePageId) renderPage();
      showToast("ノートの順番を保存しました。");
    } catch (error) { showToast(error.message); }
    finally { noteOrderSaving = false; row.classList.remove("dragging"); }
  });
  handle.addEventListener("dragend", () => { draggedNote = null; row.classList.remove("dragging"); clearNoteDropHints(); });
}

function showEditor(note = null) {
  editorEmpty.classList.toggle("hidden", Boolean(note) || state.activeNoteId === "draft");
  noteForm.classList.toggle("hidden", !(note || state.activeNoteId === "draft"));
  if (!note && state.activeNoteId !== "draft") { closeBlockEditor(); return; }
  showBlockEditor(note);
  $("#editing-status").textContent = blockDrafts.has(editorKey) ? "未保存の変更があります" : note ? `最終更新 ${formatDate(note.updatedAt)}` : "新しいノート";
  $("#delete-note-button").classList.toggle("hidden", !note);
  $("#move-note-button").classList.toggle("hidden", !note);
  if (!note) $("#note-title").focus();
  if (typeof autosaveEditorShown === "function") autosaveEditorShown();
}

function render() {
  renderTree(); renderHome();
  $("#guide-view").classList.toggle("hidden", !state.manualOpen);
  $("#guide-button").classList.toggle("active", state.manualOpen);
  if (state.manualOpen) {
    $("#trash-view").classList.add("hidden"); homeView.classList.add("hidden"); pageView.classList.add("hidden");
    $("#trash-button").classList.remove("active"); $("#home-button").classList.remove("active");
    $("#breadcrumbs").textContent = "わたしの場所 / 取扱説明書";
    return;
  }
  $("#trash-view").classList.toggle("hidden", !state.trashOpen);
  $("#trash-button").classList.toggle("active", state.trashOpen);
  if (state.trashOpen) {
    homeView.classList.add("hidden"); pageView.classList.add("hidden");
    $("#home-button").classList.remove("active"); $("#breadcrumbs").textContent = "わたしの場所 / ゴミ箱";
    renderTrashEntries(); return;
  }
  const isHome = state.activePageId === null;
  homeView.classList.toggle("hidden", !isHome);
  pageView.classList.toggle("hidden", isHome);
  if (isHome) {
    const crumbs = $("#breadcrumbs"); crumbs.replaceChildren();
    const root = document.createElement("span"); root.textContent = "わたしの場所";
    const divider = document.createElement("span"); divider.className = "crumb-separator"; divider.textContent = "/";
    const leaf = document.createElement("strong"); leaf.textContent = "ホーム"; crumbs.append(root, divider, leaf);
  } else { renderPage(); }
}

function goHome() {
  return navigateEditor(() => {
    closeBlockEditor(); state.manualOpen = false; state.trashOpen = false; state.activePageId = null; state.activeNoteId = null; render();
    window.scrollTo({ top: 0, behavior: "smooth" });
  });
}

function openPage(id, noteId = null) {
  return navigateEditor(() => {
    closeBlockEditor(); state.manualOpen = false; state.trashOpen = false; state.activePageId = id; state.activeNoteId = noteId;
    let page = findPage(id);
    while (page?.parentId) { state.expanded.add(page.parentId); page = findPage(page.parentId); }
    render(); showEditor(noteId ? state.notes.find(note => note.id === noteId) : null);
    window.scrollTo({ top: 0, behavior: "smooth" });
  });
}

function selectNote(id) {
  return navigateEditor(() => {
    const note = state.notes.find(entry => entry.id === id); if (!note) return;
    closeBlockEditor(); state.manualOpen = false; state.trashOpen = false; state.activePageId = note.pageId; state.activeNoteId = id;
    render(); showEditor(note);
  });
}

function startNewNote() {
  return navigateEditor(() => {
    if (!state.activePageId) {
      const first = state.pages.find(page => state.notes.some(note => note.pageId === page.id)) || state.pages[0];
      if (!first) { void createPage(null); return; }
      state.activePageId = first.id;
    }
    closeBlockEditor(); state.manualOpen = false; state.trashOpen = false; state.activeNoteId = "draft";
    render(); showEditor(null);
  });
}

async function createPage(parentId) {
  if (!(await prepareEditorOperation())) return;
  const name = window.prompt(parentId ? "子ページの名前を入力してください" : "ページの名前を入力してください");
  if (name === null) return;
  pageSaving = true;
  try {
    const page = await api("/api/pages", { name, parentId: parentId || "" });
    state.manualOpen = false; state.trashOpen = false; state.pages.push(page); state.activePageId = page.id; state.activeNoteId = null;
    if (parentId) state.expanded.add(parentId);
    render(); showEditor(null); showToast("ページを追加しました。");
  } catch (error) { showToast(error.message); }
  finally { pageSaving = false; }
}

function openGuide() {
  return navigateEditor(() => {
    closeBlockEditor(); state.manualOpen = true; render();
    window.scrollTo({ top: 0, behavior: "smooth" });
  });
}

function closeGuide() {
  state.manualOpen = false; render(); window.scrollTo({ top: 0, behavior: "smooth" });
}

async function renamePage(page) {
  if (pageSaving) return;
  const name = window.prompt("新しいページ名を入力してください", page.name);
  if (name === null) return;
  pageSaving = true;
  try {
    await api("/api/pages/rename", { id: page.id, name });
    page.name = name.trim(); render(); showToast("ページ名を変更しました。");
  } catch (error) { showToast(error.message); }
  finally { pageSaving = false; }
}

async function removePage(page) {
  if (!(await prepareEditorOperation())) return;
  const removing = new Set([page.id]);
  let changed = true;
  while (changed) {
    changed = false;
    for (const entry of state.pages) if (removing.has(entry.parentId) && !removing.has(entry.id)) { removing.add(entry.id); changed = true; }
  }
  rememberBlockDraft();
  if ([...removing].some((id) => blockDrafts.has(`draft:${id}`))) { showToast("新しいノートの下書きを保存してから、ページをゴミ箱へ移動してください。"); return; }
  if (!window.confirm(`「${page.name}」と、その子ページ・ノートをゴミ箱へ移動しますか？\n削除した項目は30日後に完全に削除されます。`)) return;
  const editing = pageDraftsForTrash(removing);
  pageSaving = true;
  setNoteSaving(true);
  try {
    const result = await api("/api/pages/delete", { id: page.id, ...editing });
    offerDeletionUndo({ id: page.id, type: "page", name: page.name }, result.trashId);
    for (const note of state.notes) if (removing.has(note.pageId)) blockDrafts.delete(note.id);
    state.pages = state.pages.filter((entry) => !removing.has(entry.id));
    if (removing.has(state.activePageId)) { editorKey = null; deletedBlocks = []; }
    state.notes = state.notes.filter((note) => !removing.has(note.pageId));
    if (removing.has(state.activePageId)) { state.activePageId = null; state.activeNoteId = null; }
    render(); showToast("ページをゴミ箱へ移動しました。30日間は復元できます。");
  } catch (error) { showToast(error.message); }
  finally { pageSaving = false; setNoteSaving(false); }
}

$("#home-button").addEventListener("click", goHome);
$("#home-help").addEventListener("click", openGuide);
$("#guide-button").addEventListener("click", openGuide);
$("#guide-close").addEventListener("click", closeGuide);
$("#add-root-page").addEventListener("click", () => createPage(null));
$("#home-add-page").addEventListener("click", () => createPage(null));
$("#home-new-note").addEventListener("click", startNewNote);
$("#new-note-button").addEventListener("click", startNewNote);
$("#empty-new-note").addEventListener("click", startNewNote);
$("#search").addEventListener("input", (event) => { if (editorBusy()) { event.target.value = state.query; return; } state.query = event.target.value.trim(); render(); if (state.activePageId) { const note = state.notes.find((item) => item.id === state.activeNoteId); showEditor(note || null); } });

noteForm.addEventListener("submit", async (event) => {
  event.preventDefault();
  if (noteSaving || navigationPromise) return;
  const saved = await saveEditor(true, true);
  showToast(saved ? "ノートを保存しました。" : "保存できませんでした。入力内容は残しています。もう一度お試しください。");
});

function editorValues(pageId) {
  const blocks = blockValues();
  const legacyContent = (id) => editorBlocks.find((block) => block.id === `legacy-${id}`)?.content || "";
  return {
    pageId,
    ...(state.notes.find(note => note.id === state.activeNoteId)?.version ? { baseVersion: state.notes.find(note => note.id === state.activeNoteId).version } : {}),
    title: $("#note-title").value,
    body: legacyContent("body"),
    memo: legacyContent("memo"),
    reflection: legacyContent("reflection"),
    ...blocks
  };
}

function setNoteSaving(saving) {
  noteSaving = saving;
  noteForm.querySelectorAll("input, textarea, button").forEach((control) => { control.disabled = saving; });
  $("#move-note-form").querySelectorAll("select, button").forEach((control) => { control.disabled = saving; });
  updateBlockUndo();
  if (typeof updateSaveStatus === "function") updateSaveStatus();
}

$("#move-note-button").addEventListener("click", async () => {
  if (!(await prepareEditorOperation()) || !state.notes.some((note) => note.id === state.activeNoteId)) return;
  $("#move-note-error").textContent = "";
  $("#move-note-error").classList.add("hidden");
  const select = $("#move-note-page");
  select.replaceChildren();
  const placeholder = document.createElement("option");
  placeholder.value = ""; placeholder.textContent = "移動先を選んでください";
  placeholder.disabled = true; placeholder.selected = true; select.append(placeholder);
  for (const page of state.pages) {
    const names = [page.name];
    let parent = findPage(page.parentId);
    while (parent) { names.unshift(parent.name); parent = findPage(parent.parentId); }
    const option = document.createElement("option");
    option.value = page.id;
    option.textContent = names.join(" / ") + (page.id === state.activePageId ? "（現在のページ）" : "");
    option.disabled = page.id === state.activePageId;
    select.append(option);
  }
  moveNoteDialog.showModal();
});

$("#cancel-move-note").addEventListener("click", () => { if (!noteSaving) moveNoteDialog.close(); });
moveNoteDialog.addEventListener("cancel", (event) => { if (noteSaving) event.preventDefault(); });
// 保存中は全操作を無効化してフォーカスが外れるため、documentでもEscapeを止める。
document.addEventListener("keydown", (event) => {
  if (moveNoteDialog.open && noteSaving && event.key === "Escape") event.preventDefault();
}, true);

$("#move-note-form").addEventListener("submit", async (event) => {
  event.preventDefault();
  if (!(await prepareEditorOperation())) return;
  const id = state.activeNoteId;
  const pageId = $("#move-note-page").value;
  if (noteSaving || activeImageUploads || !state.notes.some((note) => note.id === id) || !findPage(pageId) || pageId === state.activePageId) return;
  const values = editorValues(pageId);
  setNoteSaving(true);
  try {
    // 内容と所属先を1回で保存し、成功するまで画面側の所属先も変更しない。
    const note = await api("/api/notes/update", { ...values, id });
    const index = state.notes.findIndex((item) => item.id === note.id);
    state.notes[index] = note;
    acceptBlockSave();
    moveNoteDialog.close();
    setNoteSaving(false);
    openPage(note.pageId); selectNote(note.id);
    showToast("ノートを移動しました。");
  } catch (error) {
    $("#move-note-error").textContent = error.message;
    $("#move-note-error").classList.remove("hidden");
  }
  finally { setNoteSaving(false); }
});

$("#delete-note-button").addEventListener("click", async () => {
  if (!(await prepareEditorOperation())) return;
  const note = state.notes.find((item) => item.id === state.activeNoteId);
  if (!note || !window.confirm(`「${note.title}」をゴミ箱へ移動しますか？\n入力中の内容も一緒に保管します。\n削除した項目は30日後に完全に削除されます。`)) return;
  rememberBlockDraft();
  const values = blockDrafts.has(note.id) ? editorValues(note.pageId) : {};
  setNoteSaving(true);
  try {
    const result = await api("/api/notes/delete", { id: note.id, ...values });
    offerDeletionUndo({ id: note.id, type: "note", name: note.title }, result.trashId);
    acceptBlockSave();
    state.notes = state.notes.filter((item) => item.id !== note.id); state.activeNoteId = null;
    renderPage(); showEditor(null); renderHome(); showToast("ノートをゴミ箱へ移動しました。30日間は復元できます。");
  } catch (error) { showToast(error.message); }
  finally { setNoteSaving(false); }
});

document.addEventListener("keydown", (event) => {
  if ((event.metaKey || event.ctrlKey) && event.key.toLowerCase() === "k") { event.preventDefault(); $("#search").focus(); }
  if (event.key === "Escape" && document.activeElement === $("#search")) { $("#search").value = ""; state.query = ""; render(); }
});

async function init() {
  try {
    const data = await api("/api/bootstrap");
    state.pages = data.pages; state.notes = data.notes;
    render();
    if (data.notice) showToast(data.notice);
  } catch (error) {
    document.body.innerHTML = `<main style="max-width:560px;margin:15vh auto;padding:24px;font-family:sans-serif;color:#55504f"><h1>ノートを読み込めませんでした</h1><p>${error.message}</p><p>起動スクリプトからアプリを再起動してください。</p></main>`;
  }
}
init();
