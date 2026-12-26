// Touch keyboard only. Never focus the native editor or submit its form.
window.createWhaleIME = function(field, render) {
  let raw = "", mode = "zh", shift = false;
  let options = [];
  const state = () => ({raw, candidates: options.map(o => o.text), mode, shift});
  function update(text = raw) {
    if (raw !== text) {
      raw = text;
      options = window.whalePinyin(raw, true);
    }
    render(state());
    return true;
  }
  function insert(text, remaining = "") {
    const {selectionStart: start, selectionEnd: end, value, maxLength} = field;
    // Dictation can supply a draft longer than maxLength. Always allow shortening it.
    const length = value.length - (end - start) + text.length;
    if (maxLength >= 0 && length > maxLength && length >= value.length) return false;
    field.setRangeText(text, start, end, "end");
    shift = false;
    update(remaining);
    field.dispatchEvent(new Event("input", {bubbles: true}));
    return true;
  }
  function flush(suffix = "") {
    if (!raw && !suffix) return true;
    // Commit atomically so the length limit cannot swallow the unconverted tail.
    const first = options[0];
    return insert((first ? first.text + raw.slice(first.n) : raw) + suffix);
  }
  function edit(key) {
    if (key === "backspace" && raw) return update(raw.slice(0, -1));
    if (!flush()) return false;
    const {selectionStart: start, selectionEnd: end, value} = field;
    const left = start - (/[\uDC00-\uDFFF]/.test(value.charAt(start - 1)) ? 2 : 1);
    const right = end + (/[\uD800-\uDBFF]/.test(value.charAt(end)) ? 2 : 1);
    if (key === "backspace") {
      if (start === end) {
        if (!start) return true;
        field.setSelectionRange(Math.max(0, left), end);
      }
      return insert("");
    }
    const pos = key === "left" ? (start === end ? Math.max(0, left) : start)
                               : (start === end ? Math.min(value.length, right) : end);
    field.setSelectionRange(pos, pos);
    return true;
  }
  function press(key) {
    if (Number.isInteger(key)) {
      const choice = options[key];
      return !!choice && insert(choice.text, raw.slice(choice.n));
    }
    if (key === "backspace" || key === "left" || key === "right") return edit(key);
    if (key === "space") return options.length ? press(0) : flush(raw ? "" : " ");
    if (key === "raw") return insert(raw);
    if (key === "shift") { shift = !shift; return update(); }
    if (key === "zh" || key === "en" || key === "123") {
      if (!flush()) return false;
      mode = key;
      shift = false;
      return update();
    }
    if (typeof key !== "string" || Array.from(key).length !== 1 || /[\r\n]/.test(key)) return false;
    if (mode === "zh" && !shift && /^[a-z]$/.test(key)) {
      if (field.maxLength >= 0 && field.value.length >= field.maxLength &&
          field.selectionStart === field.selectionEnd) return false;
      return raw.length < 96 && update(raw + key);
    }
    return flush(shift ? key.toUpperCase() : key);
  }
  function clear() { shift = false; return update(""); }
  update();
  return {press, flush: () => flush(), clear, state};
};
