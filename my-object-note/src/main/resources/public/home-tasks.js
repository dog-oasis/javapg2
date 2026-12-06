let homeTaskData = { tasks: "v1", routines: "v1" };
let homeTaskBaseline = JSON.stringify(homeTaskData);
let homeTaskVersion = 0, homeTaskDate = "", homeTaskGeneration = 0;
let homeTasksLoaded = false, homeTaskError = null, homeTaskTimer = null, homeTaskFlight = null;
let homeTaskUncertain = null, homeTaskComposing = false, homeTaskRefreshing = false;
let homeNavigationFlight = null, homeNavigationTarget = null;

function homeDirty() { return homeTasksLoaded && (homeTaskUncertain || JSON.stringify(homeTaskData) !== homeTaskBaseline); }
function homeNeedsSave() { return Boolean(homeDirty() || homeTaskFlight); }
function homeTaskStatus() {
  $("#home-task-status").textContent = !homeTasksLoaded ? "読み込み待ち" : homeTaskFlight ? "保存中…" : homeTaskError && homeDirty() ? "保存できませんでした" : homeDirty() ? "編集中" : "✓ 保存済み";
  $("#home-task-error").textContent = homeTaskError ? `${homeTaskError.message} 「保存する」で再試行できます。` : "";
  $("#home-task-error").classList.toggle("hidden", !homeTaskError);
}
function scheduleHomeTasks() {
  clearTimeout(homeTaskTimer); homeTaskTimer = null;
  if (!homeDirty() || homeTaskComposing || homeTaskError || homeTaskFlight || homeNavigationFlight) return;
  homeTaskTimer = setTimeout(() => { homeTaskTimer = null; void saveHomeTasks(false); }, 1500);
}
function renderHomeTasks() {
  for (const [key, selector] of [["tasks", "#today-tasks"], ["routines", "#daily-routines"]]) {
    $(selector).replaceChildren(checklistView(homeTaskData[key], content => {
      homeTaskData[key] = content; homeTaskGeneration++; homeTaskError = null;
      homeTaskStatus(); scheduleHomeTasks();
    }, composing => { homeTaskComposing = composing; if (composing) clearTimeout(homeTaskTimer); else scheduleHomeTasks(); }));
  }
}
async function refreshHomeTasks() {
  if (homeTaskRefreshing || homeNeedsSave() || homeTaskComposing) return;
  homeTaskRefreshing = true;
  const generation = homeTaskGeneration, version = homeTaskVersion;
  try {
    const result = await api("/api/home-tasks");
    if (generation !== homeTaskGeneration || version !== homeTaskVersion || homeNeedsSave()) return;
    const next = { tasks: result.tasks, routines: result.routines };
    const changed = !homeTasksLoaded || JSON.stringify(next) !== JSON.stringify(homeTaskData);
    homeTaskData = next; homeTaskBaseline = JSON.stringify(next); homeTaskVersion = result.version; homeTaskDate = result.date;
    homeTasksLoaded = true; homeTaskError = null;
    if (changed) renderHomeTasks();
    $("#home-task-panels").inert = Boolean(homeNavigationFlight);
  } catch (error) { homeTaskError = error; }
  finally { homeTaskRefreshing = false; homeTaskStatus(); }
}
function homeSnapshotMatches(result, snapshot) {
  return result.tasks === snapshot.tasks && result.routines === (result.date === snapshot.date ? snapshot.routines : checklistEncode(checklistDecode(snapshot.routines).map(item => ({ ...item, done: false }))));
}
async function saveHomeSnapshot() {
  const snapshot = homeTaskUncertain || { ...structuredClone(homeTaskData), version: homeTaskVersion, date: homeTaskDate };
  let result;
  try { result = await api("/api/home-tasks", snapshot); }
  catch (error) {
    let saved;
    try { saved = await api("/api/home-tasks"); } catch { /* The live inputs remain unchanged. */ }
    if (!saved || !homeSnapshotMatches(saved, snapshot)) {
      homeTaskUncertain = !error.status || (!saved && homeTaskUncertain) ? snapshot : null;
      throw error;
    }
    result = saved;
  }
  homeTaskUncertain = null;
  // A rollover clears only checks, including edits typed while the old day's save was pending.
  if (result.date !== homeTaskDate) {
    homeTaskData.routines = checklistEncode(checklistDecode(homeTaskData.routines).map(item => ({ ...item, done: false })));
    renderHomeTasks(); showToast("日付が変わったため、ルーティンのチェックを外しました。登録した項目とタスクは残しています。");
  }
  homeTaskBaseline = JSON.stringify({ tasks: result.tasks, routines: result.routines });
  homeTaskVersion = result.version; homeTaskDate = result.date; homeTaskError = null;
}
async function saveHomeTasks(drain = true) {
  clearTimeout(homeTaskTimer); homeTaskTimer = null;
  if (!homeTasksLoaded) { await refreshHomeTasks(); return homeTasksLoaded; }
  if (homeTaskComposing) return false;
  while (homeTaskFlight) if (!(await homeTaskFlight)) return false;
  do {
    if (!homeDirty()) { homeTaskStatus(); return true; }
    homeTaskFlight = Promise.resolve().then(saveHomeSnapshot).then(() => true).catch(error => { homeTaskError = error; return false; });
    homeTaskStatus();
    const ok = await homeTaskFlight; homeTaskFlight = null; homeTaskStatus();
    if (!ok) return false;
    if (!drain) { scheduleHomeTasks(); return true; }
  } while (homeDirty());
  return true;
}
function navigateHomeTasks(action) {
  homeNavigationTarget = action;
  if (homeNavigationFlight) return homeNavigationFlight;
  $("#home-task-panels").inert = true;
  homeNavigationFlight = Promise.resolve().then(async () => {
    if (!(await saveHomeTasks(true))) { homeNavigationTarget = null; showToast("タスクを保存できなかったため移動していません。入力内容は残しています。"); return false; }
    const next = homeNavigationTarget; homeNavigationTarget = null;
    if (next) return navigateEditor(next);
    return true;
  }).finally(() => { homeNavigationFlight = null; $("#home-task-panels").inert = !homeTasksLoaded; scheduleHomeTasks(); });
  return homeNavigationFlight;
}
$("#save-home-tasks").addEventListener("click", async () => {
  const saved = await saveHomeTasks(true);
  showToast(saved ? "タスクを保存しました。" : "入力内容は残しています。表示された案内を確認して再試行してください。");
});
window.addEventListener("beforeunload", event => { if (homeNeedsSave()) { event.preventDefault(); event.returnValue = ""; } });
window.addEventListener("focus", () => { if (!document.hidden) void refreshHomeTasks(); });
document.addEventListener("visibilitychange", () => { if (!document.hidden) void refreshHomeTasks(); });
setInterval(() => { if (!document.hidden) void refreshHomeTasks(); }, 30000);
void refreshHomeTasks();
