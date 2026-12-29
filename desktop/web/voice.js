// Only the speaker button can open an output. One playback owns its HTTP
// stream, Web Audio sources and portrait clock, including during cold start.
function desktopVoice(api,finish,inform,unavailable,release){
  "use strict";
  let context=null, current=null;
  function close(){
    const old=context;
    context=null;
    mute.setAttribute("aria-pressed","true");
    mute.title="开启小鲸朗读";
    if(old){
      release();
      void old.close().catch(()=>{});
    }
  }
  mute.onclick=e=>{
    if(!e.isTrusted||mute.hidden)return;
    if(context){finish();close();return}
    try{
      const ctx=context=new AudioContext();
      mute.setAttribute("aria-pressed","false");
      mute.title="关闭小鲸朗读";
      ctx.resume().catch(()=>{
        if(context===ctx){finish();close();inform("没能打开声音，先看文字吧。")}
      });
    }catch{close();inform("没能打开声音，先看文字吧。")}
  };
  function play({id,ticket},m){
    const ctx=context, controller=new AbortController(), {signal}=controller;
    const queue=[];
    let timer,frame,reader,volume,ended=false,started=false,aligned=false;
    let total=0,until=0,track="",shape;
    const job=current={position:0,stop(){
      clearTimeout(timer);
      cancelAnimationFrame(frame);
      controller.abort();
      if(reader&&!ended)void reader.cancel().catch(()=>{});
      volume?.disconnect();
      for(const part of queue)part.node.stop();
      if(!ended)void api.stopVoice(id).catch(()=>{});
    }};
    function fail(error){
      if(current!==job)return;
      if(error?.voiceUnavailable){unavailable(m);return}
      finish();
      inform("这句声音没跟上，先看文字吧。");
    }
    function guard(ms){
      clearTimeout(timer);
      timer=setTimeout(fail,ms);
    }
    // Follow the output timeline. A gap between chunks is not dialogue time.
    function sync(){
      if(current!==job)return;
      const now=ctx.getOutputTimestamp?.().contextTime??ctx.currentTime;
      while(queue.length&&queue[0].end<=now){
        const part=queue.shift();
        job.position=part.offset+part.node.buffer.duration;
        part.node.disconnect();
      }
      if(!queue.length&&ended){finish();return}
      const next=queue[0];
      if(next&&next.start<=now){
        job.position=next.offset+now-next.start;
        if(audio.paused){
          audio.paused=false;
          if(!started){stageAct.play(m);started=true}
          audio.dispatchEvent(new Event("playing"));
        }
        if(ended&&!aligned){
          aligned=true;
          audio.duration=total;
          stageAct.align(m.line,track,job.position*1000);
          audio.dispatchEvent(new Event("timeupdate"));
        }
        const value=track[Math.floor(job.position/.08)]||"0";
        if(value!==shape){shape=value;stageAct.mouth(value)}
      }else if(!audio.paused){shape=null;audio.pause()}
      frame=requestAnimationFrame(sync);
    }
    function enqueue(bytes,rate){
      const n=bytes.length/2, data=new DataView(bytes.buffer,bytes.byteOffset,bytes.length);
      if(total+n/rate>60)throw Error();
      const buffer=ctx.createBuffer(1,n,rate), pcm=buffer.getChannelData(0);
      for(let i=0;i<n;i++)pcm[i]=data.getInt16(2*i,true)/32768;
      // The shared director measures lips and aligns future gestures in 80 ms bins.
      const step=Math.round(rate*.08);
      for(let i=0;i<n;i+=step){
        let energy=0;
        const end=Math.min(n,i+step);
        for(let j=i;j<end;j++)energy+=pcm[j]*pcm[j];
        const level=Math.sqrt(energy/(end-i));
        track+=level<.008?"0":level<.04?"1":level<.1?"2":"3";
      }
      const node=ctx.createBufferSource();
      node.buffer=buffer;
      node.connect(volume);
      const now=ctx.currentTime,start=until>=now+.005?until:now+.055;
      node.start(start);
      until=start+buffer.duration;
      queue.push({node,start,end:until,offset:total});
      total+=buffer.duration;
      guard(4200+1000*(until-now));
      if(!frame)frame=requestAnimationFrame(sync);
    }
    async function receive(){
      guard(10000);
      if(ctx.state!=="running")await ctx.resume();
      if(signal.aborted)return;
      const response=await api.voice(id,ticket,signal);
      if(signal.aborted)return;
      const rate=Number(response.headers.get("X-JIngy-Rate"));
      if(!Number.isInteger(rate)||rate<22000||rate>26000)throw Error();
      reader=response.body.getReader();
      volume=ctx.createGain();
      volume.gain.value=.45;
      volume.connect(ctx.destination);
      // Assemble complete PCM blocks even if a network read splits a sample.
      const block=new Uint8Array(4*Math.round(rate*.08));
      let used=0;
      while(!signal.aborted){
        const {done,value}=await reader.read();
        if(signal.aborted)return;
        if(done)break;
        for(let i=0;i<value.length;){
          // A local synthesizer can deliver many seconds in one read. Bound
          // scheduled sources and give a stop or session switch time to run.
          while(until-ctx.currentTime>1.2){
            await new Promise(resolve=>setTimeout(resolve,80));
            if(signal.aborted)return;
          }
          const size=Math.min(value.length-i,block.length-used);
          block.set(value.subarray(i,i+size),used);
          used+=size;
          i+=size;
          if(used===block.length){
            enqueue(block,rate);
            used=0;
          }
        }
      }
      if(used%2)throw Error();
      if(used)enqueue(block.subarray(0,used),rate);
      if(!total)throw Error();
      ended=true;
    }
    receive().catch(fail);
  }
  return {
    available(value){
      mute.hidden=!(value&&window.AudioContext&&window.ReadableStream);
      if(mute.hidden||!context)close();
    },
    get enabled(){return !!context},
    get position(){return current?.position||0},
    play,
    stop(){
      const job=current;
      current=null;
      job?.stop();
    },
    close
  };
}
