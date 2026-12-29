// Keep AIRI's requests independent of the pending chat response.
(() => {
  "use strict";
  let token = location.hash.slice(1), closing = false, open;
  history.replaceState(null, "", "/");
  const gone = "这扇窗口断开了，重新打开小鲸吧。";
  async function post(name, body = {}, keepalive = false, signal) {
    if (!token || closing) throw Error(gone);
    const response = await fetch("/api/" + name, {
      method: "POST", headers: {"Content-Type": "application/json", "X-JIngy": token},
      credentials: "omit", mode: "same-origin", redirect: "error",
      body: JSON.stringify(body), keepalive, signal, cache: "no-store"
    }).catch(() => { throw Error(gone); });
    if (!response.ok) {
      const cause = await response.json().catch(() => ({}));
      const error = Error(cause.error || gone);
      if (name === "voice" && cause.voice === false) error.voiceUnavailable = true;
      throw error;
    }
    return name === "voice" ? response : response.json();
  }
  async function listen() {
    while (!closing) {
      try {
        const event = await post("events");
        if (event.method === "progress")
          window.dispatchEvent(new CustomEvent("jingy-progress", {detail: event}));
        else if (["begin", "resume", "finish", "clear"].includes(event.method))
          Promise.resolve(window.JIngySession[event.method](...event.args)).catch(() => {});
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
    agentStep(id, seq, data) {
      void post("agentStep", {id, seq, data}).catch(() => {});
    }
  });
  // Cancel can beat a large frame to the server. A new session must wait
  // until the previous id has been retired, even if its fetch is still alive.
  let barrier = Promise.resolve();
  // Cover both a blocked queue and a response whose body never arrives.
  // The receipt may already be committed. Never retry it or read it aloud.
  function receipt(previous, data) {
    const controller = new AbortController();
    let timer;
    const deadline = new Promise((_, reject) => {
      timer = setTimeout(() => {
        controller.abort();
        void post("stopVoice", {id: data.id}, true).catch(() => {});
        reject(Error("这句没能确认保存。"));
      }, 5000);
    });
    const send = previous.then(() => {
      if (controller.signal.aborted) throw Error(gone);
      return post("shown", data, false, controller.signal);
    });
    return Promise.race([send, deadline]).finally(() => clearTimeout(timer));
  }
  function ordered(name, data) {
    const task = name === "shown" ? receipt(barrier, data) : barrier.then(() => post(name, data));
    barrier = task.catch(() => {});
    return task;
  }
  window.jingy = Object.freeze({
    async start() { if (!open) throw Error(gone); await open; return post("start"); },
    select: title => ordered("select", {title}),
    look: (skin, room) => ordered("look", {skin, room}),
    ask: (id, question, jpeg, voice = false) => barrier.then(() => post("ask", {id, question, jpeg, voice})),
    shown: (id, ticket) => ordered("shown", {id, ticket}),
    // Reading a stream or stopping a previous id must never hold up the next turn.
    voice: (id, ticket, signal) => post("voice", {id, ticket}, false, signal),
    stopVoice: (id, release = false) => post("stopVoice", release ? {id, release} : {id}, true),
    cancel: id => ordered("cancel", {id}),
    close() {
      if (!closing) void post("close", {}, true).catch(() => {});
      closing = true;
      token = "";
    }
  });
})();
