// AIRI projection is a separate channel so the model request can await it.
(() => {
  "use strict";
  let token = location.hash.slice(1), closing = false, open;
  history.replaceState(null, "", "/");
  const gone = "这扇窗口断开了，重新打开小鲸吧。";
  async function post(name, body = {}, keepalive = false) {
    if (!token || closing) throw Error(gone);
    const response = await fetch("/api/" + name, {
      method: "POST", headers: {"Content-Type": "application/json", "X-JIngy": token},
      credentials: "omit", mode: "same-origin", redirect: "error",
      body: JSON.stringify(body), keepalive, cache: "no-store"
    }).catch(() => { throw Error(gone); });
    if (!response.ok) {
      const cause = await response.json().catch(() => ({}));
      throw Error(cause.error || gone);
    }
    return response.json();
  }
  async function listen() {
    while (!closing) {
      try {
        const {method, args} = await post("events");
        if (method === "begin" || method === "finish")
          Promise.resolve(window.JIngySession[method](...args)).catch(() => {});
      } catch {
        if (!closing) await new Promise(resolve => setTimeout(resolve, 750));
      }
    }
  }
  window.Pocket = Object.freeze({
    sessionReady() {
      if (!open) open = post("open").then(({session}) => {
        token = session;
        void listen();
      });
    },
    projected(id, data) {
      void post("projection", {id, data}).catch(() => {});
    }
  });
  // Cancel can beat a large frame to the server. A new session must wait
  // until the previous id has been retired, even if its fetch is still alive.
  let barrier = Promise.resolve();
  function ordered(name, data) {
    const task = barrier.then(() => post(name, data));
    barrier = task.catch(() => {});
    return task;
  }
  window.jingy = Object.freeze({
    async start() { if (!open) throw Error(gone); await open; return post("start"); },
    select: title => ordered("select", {title}),
    look: (skin, room) => ordered("look", {skin, room}),
    ask: (id, question, jpeg) => barrier.then(() => post("ask", {id, question, jpeg})),
    shown: (id, ticket) => ordered("shown", {id, ticket}),
    cancel: id => ordered("cancel", {id}),
    close() {
      if (!closing) void post("close", {}, true).catch(() => {});
      closing = true;
      token = "";
    }
  });
})();
