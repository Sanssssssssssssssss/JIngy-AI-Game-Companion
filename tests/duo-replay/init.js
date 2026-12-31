// No capture, audio output or network. The test provides the same messages as the host.
localStorage.removeItem("duo.outfit"); // Always open in the default outfit, even after a cancelled run.
window.Pocket={
  readerState:()=>3,currentVoice:()=>104,currentVolume:()=>55,sessions:()=>"[]",
  setInterruption(){},
  projected(){},sessionReady(){},speechRequests:0,speak(){window.Pocket.speechRequests++},
  cancel(id){Replay.cancel(id)},ask(){},delivered(){}
};
