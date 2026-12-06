// The same accessible list editor is used in notes and on the home screen.
function checklistDecode(content) {
  const lines = content.split("\n");
  if (lines.shift() !== "v1") throw new Error("チェックリストを読み込めません。バックアップを確認してください。");
  return lines.map(line => {
    const [id, done, encoded] = line.split("\t");
    return { id, done: done === "1", text: new TextDecoder("utf-8", { fatal: true }).decode(Uint8Array.from(atob(encoded), c => c.charCodeAt(0))) };
  });
}
function checklistEncode(items) {
  return "v1" + items.map(item => "\n" + item.id + "\t" + (item.done ? "1" : "0") + "\t" + btoa(Array.from(new TextEncoder().encode(item.text), c => String.fromCharCode(c)).join(""))).join("");
}
const BLOCK_COLORS = { "": ["背景色なし", ""], white: ["白", "#ffffff"], yellow: ["淡い黄色", "#fff6ce"], pink: ["ピンク", "#fce4ec"], green: ["緑", "#e5f1df"], blue: ["青", "#e4effb"], purple: ["紫", "#eee5f7"], beige: ["ベージュ", "#f2e9da"], gray: ["グレー", "#ededed"] };
function applyBlockBackground(element, color) {
  element.style.backgroundColor = BLOCK_COLORS[color || ""]?.[1] || "";
  element.classList.toggle("has-background", Boolean(color));
}
function checklistView(content, onChange = null, composing = null) {
  const items = checklistDecode(content), readOnly = !onChange;
  const root = document.createElement("div"); root.className = "checklist";
  const summary = document.createElement("p"); summary.className = "checklist-summary"; summary.setAttribute("role", "status");
  const progress = document.createElement("progress"); progress.setAttribute("aria-label", "チェック項目の進捗");
  const rows = document.createElement("div"); rows.className = "checklist-rows";
  const error = document.createElement("p"); error.className = "checklist-error"; error.setAttribute("role", "alert");
  root.append(summary, progress, rows, error);
  const removed = [];
  let dragged = null, undo;
  function update() {
    const done = items.filter(item => item.done).length, percent = items.length ? Math.round(done / items.length * 100) : 0;
    summary.textContent = `${done} / ${items.length}件完了（${percent}%）`;
    progress.max = items.length || 1; progress.value = done;
    if (undo) undo.disabled = !removed.length;
  }
  function changed() { error.textContent = ""; update(); onChange(checklistEncode(items)); }
  function button(text, label, action) {
    const button = document.createElement("button"); button.type = "button"; button.className = "block-action";
    button.textContent = text; button.setAttribute("aria-label", label); button.title = label; button.addEventListener("click", action); return button;
  }
  function move(id, target, after) {
    if (id === target) return;
    const from = items.findIndex(item => item.id === id), to = items.findIndex(item => item.id === target);
    if (from < 0 || to < 0) return;
    const [item] = items.splice(from, 1); items.splice(items.findIndex(row => row.id === target) + (after ? 1 : 0), 0, item);
    draw(id); changed();
  }
  function draw(focusId = null) {
    rows.replaceChildren();
    items.forEach((item, index) => {
      const row = document.createElement("div"); row.className = "checklist-row"; row.dataset.itemId = item.id; row.classList.toggle("done", item.done);
      const check = document.createElement("input"); check.type = "checkbox"; check.checked = item.done; check.disabled = readOnly;
      check.setAttribute("aria-label", `完了：${item.text || "チェック項目"}`);
      check.addEventListener("change", () => { item.done = check.checked; row.classList.toggle("done", item.done); changed(); });
      if (!readOnly) {
        const handle = document.createElement("span"); handle.className = "checklist-handle"; handle.textContent = "⠿"; handle.title = "チェック項目をドラッグして並び替え"; handle.draggable = true;
        handle.addEventListener("dragstart", event => { event.stopPropagation(); dragged = item.id; event.dataTransfer.setData("application/x-my-object-note-check", item.id); event.dataTransfer.effectAllowed = "move"; });
        handle.addEventListener("dragend", () => { dragged = null; rows.querySelectorAll(".check-drop-before,.check-drop-after").forEach(row => row.classList.remove("check-drop-before", "check-drop-after")); });
        row.append(handle);
        const after = event => event.clientY >= row.getBoundingClientRect().top + row.getBoundingClientRect().height / 2;
        row.addEventListener("dragover", event => {
          if (!dragged) return; event.preventDefault(); event.stopPropagation();
          rows.querySelectorAll(".check-drop-before,.check-drop-after").forEach(row => row.classList.remove("check-drop-before", "check-drop-after"));
          row.classList.add(after(event) ? "check-drop-after" : "check-drop-before");
        });
        row.addEventListener("drop", event => { if (!dragged) return; event.preventDefault(); event.stopPropagation(); const id = dragged; dragged = null; move(id, item.id, after(event)); });
      }
      row.append(check);
      const text = document.createElement(readOnly ? "span" : "input"); text.className = "checklist-text";
      if (readOnly) text.textContent = item.text || "（未入力）";
      else {
        text.type = "text"; text.value = item.text; text.maxLength = 2000; text.placeholder = "チェック項目を入力"; text.setAttribute("aria-label", "チェック項目の内容");
        text.addEventListener("input", () => { item.text = text.value; check.setAttribute("aria-label", `完了：${item.text || "チェック項目"}`); changed(); });
        if (composing) { text.addEventListener("compositionstart", () => composing(true)); text.addEventListener("compositionend", () => composing(false)); }
      }
      row.append(text);
      if (!readOnly) {
        const up = button("↑", "チェック項目を上へ", () => move(item.id, items[index - 1]?.id, false)); up.disabled = index === 0;
        const down = button("↓", "チェック項目を下へ", () => move(item.id, items[index + 1]?.id, true)); down.disabled = index === items.length - 1;
        row.append(up, down, button("削除", "チェック項目を削除", () => { removed.push({ item, index }); items.splice(index, 1); draw(); changed(); }));
      }
      rows.append(row);
      if (focusId === item.id && !readOnly) text.focus();
    });
    update();
  }
  if (!readOnly) {
    const actions = document.createElement("div"); actions.className = "checklist-actions";
    const add = button("＋ チェック項目を追加", "チェック項目を追加", () => {
      if (items.length >= 200) { error.textContent = "チェック項目は200個までです。不要な項目を減らしてから追加してください。"; return; }
      const item = { id: crypto.randomUUID(), done: false, text: "" }; items.push(item); draw(item.id); changed();
    }); add.className = "soft-button checklist-add";
    undo = button("元に戻す", "チェック項目の削除を元に戻す", () => {
      if (!removed.length) return;
      if (items.length >= 200) { error.textContent = "先に不要なチェック項目を減らしてください。"; return; }
      const value = removed.pop(); items.splice(Math.min(value.index, items.length), 0, value.item); draw(value.item.id); changed();
    }); undo.classList.add("checklist-undo"); actions.append(add, undo); root.append(actions);
  }
  draw(); return root;
}
