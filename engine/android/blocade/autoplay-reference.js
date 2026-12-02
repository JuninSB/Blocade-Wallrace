function effect(arg) {
  if (arg === false) { alive = false; clearInterval(intervalId); return; }
  if (arg && arg !== true) {
    inflight = false;
    if (!alive || !arg.headers) return;
    const h = arg.headers;
    const actionText = h.get("status");
    if (!actionText) return;
    const current = viewRef.current;
    if (!current || current.status !== "active" || current.pending || current.display.turn !== seat) return;
    if (encodeURIComponent(JSON.stringify(current.display)) !== h.get("state")) return;
    const action = JSON.parse(actionText);
    if (action.type) submit(action);
    return;
  }
  if (arg === true && !alive) return;
  if (inflight) return;
  const current = viewRef.current;
  if (!current || !current.display || current.pending) return;
  if (current.status !== "active" && current.display.winner == null) return;
  const payload = encodeURIComponent(JSON.stringify(current.display));
  inflight = true;
  const req = fetch("http://127.0.0.1:37461/" + seat + payload);
  req.then(effect, effect);
  if (arg !== true) {
    intervalId = setInterval(effect, 1000, true);
    return effect.bind(null, false);
  }
}
