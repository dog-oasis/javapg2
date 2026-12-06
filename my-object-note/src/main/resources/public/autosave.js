// One writer per editor: acknowledge a captured snapshot without replacing newer input.
const AUTOSAVE_DELAY_MS = 1500;
let autoSaveTimer = null;
let autoSaveInFlight = null;
let autoSaveError = null;
let autoObserved = "";
let autoLastEdit = 0;
let editorComposing = false;
let navigationPending = null;
let navigationPromise = null;
let editorOperationPending = false;
const draftNoteIds = new Map();
let unacknowledgedUpdate = null;
let lastDeletedItem = null;
let deletionUndoBusy = false;

function editorSnapshot() {
  syncBlockInputs();
  return { title: $("#note-title").value, blocks: structuredClone(editorBlocks) };
}

function editorIsDirty() {
  // Even a return to the old text must settle an uncertain save before leaving.
  return Boolean(editorKey && (unacknowledgedUpdate?.key === editorKey || draftNoteIds.has(editorKey)
    || JSON.stringify(editorSnapshot()) !== editorBaseline));
}

function updateSaveStatus() {
  const dirty = editorIsDirty();
  const note = state.notes.find(item => item.id === editorKey);
  const message = autoSaveInFlight || noteSaving ? "保存中…" : autoSaveError && dirty ? "保存できませんでした" : dirty || !note ? "編集中" : "✓ 保存済み";
  const status = $("#save-state");
  if (status.textContent !== message) status.textContent = message;
  status.dataset.state = autoSaveError && dirty ? "error" : dirty ? "editing" : "saved";
  $("#last-saved").textContent = note ? `最終保存：${new Intl.DateTimeFormat("ja-JP", { month: "numeric", day: "numeric", hour: "2-digit", minute: "2-digit", second: "2-digit" }).format(new Date(note.updatedAt))}` : "まだ保存されていません";
  $("#save-error").classList.toggle("hidden", !(autoSaveError && dirty));
  $("#save-error").textContent = autoSaveError && dirty ? `${autoSaveError.message} 「保存する」で再試行できます。` : "";
}

function scheduleAutoSave() {
  clearTimeout(autoSaveTimer); autoSaveTimer = null;
  if (!editorKey || !editorIsDirty() || autoSaveError || navigationPromise || editorOperationPending || editorComposing || autoSaveInFlight || activeImageUploads || noteSaving) return;
  autoSaveTimer = setTimeout(() => { autoSaveTimer = null; void saveEditor(false); }, Math.max(0, AUTOSAVE_DELAY_MS - (Date.now() - autoLastEdit)));
}

function autosaveChanged() {
  if (!editorKey) return;
  const fingerprint = JSON.stringify(editorSnapshot());
  if (fingerprint !== autoObserved) {
    autoObserved = fingerprint; autoLastEdit = Date.now(); autoSaveError = null;
  }
  updateSaveStatus(); scheduleAutoSave();
}

function autosaveEditorShown() {
  clearTimeout(autoSaveTimer); autoSaveTimer = null;
  autoObserved = JSON.stringify(editorSnapshot());
  updateSaveStatus(); scheduleAutoSave();
}

function snapshotMatchesNote(snapshot, note) {
  const title = snapshot.title.trim() || "無題のノート";
  return title === note.title && JSON.stringify(snapshot.blocks) === JSON.stringify(note.blocks);
}

async function saveCapturedEditor() {
  const key = editorKey, pageId = state.activePageId, creating = state.activeNoteId === "draft";
  let snapshot = editorSnapshot(), removals = [...deletedBlocks], values = editorValues(pageId);
  if (creating) {
    if (!draftNoteIds.has(key)) draftNoteIds.set(key, { id: crypto.randomUUID(), snapshot, removals, values });
    ({ snapshot, removals, values } = draftNoteIds.get(key));
  } else if (unacknowledgedUpdate?.key === key) {
    ({ snapshot, removals, values } = unacknowledgedUpdate);
  }
  const id = creating ? draftNoteIds.get(key).id : state.activeNoteId;
  let note;
  try {
    note = await api(creating ? "/api/notes" : "/api/notes/update", creating ? { ...values, clientNoteId: id } : { ...values, id });
  } catch (error) {
    // A lost response may follow a committed transaction. Only acknowledge an exact match.
    let saved;
    try { saved = (await api("/api/bootstrap")).notes.find(item => item.id === id); } catch { /* Keep the original error and the draft. */ }
    if (!saved || saved.pageId !== pageId || !snapshotMatchesNote(snapshot, saved)) {
      if (creating && [400, 500].includes(error.status)) draftNoteIds.delete(key);
      if (!creating) unacknowledgedUpdate = !error.status || (!saved && unacknowledgedUpdate?.key === key) ? { key, snapshot, removals, values } : null;
      throw error;
    }
    note = saved;
  }
  const index = state.notes.findIndex(item => item.id === note.id);
  if (index < 0) state.notes.push(note); else state.notes[index] = note;
  if (editorKey !== key) throw new Error("保存先が変わりました。入力内容を確認してください。");
  blockDrafts.delete(key); draftNoteIds.delete(key);
  unacknowledgedUpdate = null;
  editorKey = note.id; state.activeNoteId = note.id;
  const acknowledged = snapshotMatchesNote(snapshot, note);
  editorBaseline = JSON.stringify(acknowledged ? snapshot : { title: note.title, blocks: note.blocks });
  if (acknowledged) {
    const tokens = new Set(removals.map(item => item.token));
    deletedBlocks = deletedBlocks.filter(item => !tokens.has(item.token));
    if (removals.length) $("#block-undo-status").textContent = "削除した項目をゴミ箱へ移動しました。30日間はゴミ箱から復元できます。";
  }
  autoSaveError = null;
  rememberBlockDraft();
  $("#delete-note-button").classList.remove("hidden"); $("#move-note-button").classList.remove("hidden");
  renderPage(); renderHome();
  return true;
}

async function saveEditor(drain = true, forceCreate = false) {
  clearTimeout(autoSaveTimer); autoSaveTimer = null;
  if (editorComposing) return false;
  if (activeImageUploads) await fileUploadQueue;
  while (autoSaveInFlight) if (!(await autoSaveInFlight)) return false;
  if (noteSaving) return false;
  do {
    if (!editorKey || (!editorIsDirty() && !(forceCreate && state.activeNoteId === "draft"))) { autoSaveError = null; updateSaveStatus(); return true; }
    autoSaveInFlight = Promise.resolve().then(saveCapturedEditor).catch(error => {
      // The live editor is retained, including items deleted after the captured snapshot.
      rememberBlockDraft(); autoSaveError = error; return false;
    });
    updateSaveStatus(); updateBlockUndo();
    const ok = await autoSaveInFlight;
    autoSaveInFlight = null;
    updateSaveStatus(); updateBlockUndo();
    if (!ok) return false;
    if (!drain) { scheduleAutoSave(); return true; }
    if (activeImageUploads) await fileUploadQueue;
  } while (editorIsDirty());
  updateSaveStatus(); return true;
}

// Keep the fast path synchronous for ordinary clean navigation; queued clicks use the latest target.
function navigateEditor(action) {
  if (typeof homeNeedsSave === "function" && homeNeedsSave()) return navigateHomeTasks(action);
  if (noteSaving || pageSaving || trashSaving || editorOperationPending) return Promise.resolve(false);
  rememberBlockDraft();
  if (!navigationPromise && !editorIsDirty() && !autoSaveInFlight && !activeImageUploads) {
    autoSaveError = null; return action();
  }
  navigationPending = action;
  if (navigationPromise) return navigationPromise;
  noteForm.inert = true;
  navigationPromise = Promise.resolve().then(async () => {
    if (!(await saveEditor(true))) {
      navigationPending = null;
      showToast(editorComposing ? "入力中の文字を確定してから、もう一度移動してください。" : "保存できなかったため移動していません。入力内容は残しています。"); return false;
    }
    const next = navigationPending; navigationPending = null;
    if (next) return await next();
    return true;
  }).finally(() => {
    navigationPromise = null; noteForm.inert = false;
    updateSaveStatus(); scheduleAutoSave();
  });
  return navigationPromise;
}

async function prepareEditorOperation() {
  if (navigationPromise || noteSaving || pageSaving || trashSaving || editorOperationPending) return false;
  editorOperationPending = true;
  noteForm.inert = true;
  try {
    if (typeof homeNeedsSave === "function" && homeNeedsSave() && !(await saveHomeTasks(true))) return false;
    return await saveEditor(true);
  }
  finally { noteForm.inert = false; editorOperationPending = false; }
}

noteForm.addEventListener("compositionstart", () => { editorComposing = true; clearTimeout(autoSaveTimer); });
noteForm.addEventListener("compositionend", () => { editorComposing = false; rememberBlockDraft(); });

function offerDeletionUndo(item, trashId) {
  if (!trashId) return;
  lastDeletedItem = { ...item, trashId };
  $("#delete-undo-text").textContent = `「${item.name}」をゴミ箱へ移動しました。`;
  $("#delete-undo-notice").classList.remove("hidden");
}

$("#dismiss-delete-undo").addEventListener("click", () => { if (!deletionUndoBusy) $("#delete-undo-notice").classList.add("hidden"); });
$("#undo-trash-deletion").addEventListener("click", async () => {
  if (!lastDeletedItem || deletionUndoBusy || !(await prepareEditorOperation())) return;
  const item = lastDeletedItem; deletionUndoBusy = true;
  $("#undo-trash-deletion").disabled = true; setNoteSaving(true);
  try {
    const result = await api("/api/trash/restore", { id: item.trashId });
    closeBlockEditor(); state.pages = result.pages; state.notes = result.notes; state.trashOpen = false;
    const note = item.type === "note" ? state.notes.find(note => note.id === item.id) : null;
    state.activePageId = note ? note.pageId : item.id; state.activeNoteId = note ? note.id : null;
    $("#delete-undo-notice").classList.add("hidden"); lastDeletedItem = null;
    render(); showEditor(note); showToast("削除した内容を元に戻しました。");
  } catch {
    $("#delete-undo-text").textContent = "元に戻せませんでした。入力内容は残しています。ゴミ箱から復元先と保存状態を確認してください。";
  } finally {
    deletionUndoBusy = false; $("#undo-trash-deletion").disabled = false; setNoteSaving(false);
  }
});
