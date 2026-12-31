// A single interpretation feeds the voice, portrait and props. This module
// has no DOM, timers, model calls or knowledge of the current outfit.
const performanceScore=(()=>{
  // Shoulder motion in fractions of the original portrait (% x, % y, degrees).
  // Intensity scales distance, never speech rate, facial anatomy or lip sync.
  const base={
    倾听:[480,"heard", [0,.86,-.7],[0,-.22]],
    思考:[680,"question", [0,0,-1.65],[0,0,-1.4]],
    讲解:[680,"eureka", [.9,0,1]],
    吐槽:[680,"glimmer", [-.8,0,-1.5],[.35,0,.6]],
    关心:[1050,"nest", [0,1.4,1]],
    开心:[540,"cheeks", [0,-.61,-1],[0,.42]],
    惊讶:[580,"startle", [-1,-1.2,-2.1],[.38,.51,.85],[0,-.18]]
  };
  // Wire IDs have stable meaning. Motion 8–11 can accompany different moods.
  const moves=[
    null,
    [560,"倾听", [0,-.35],[0,1.65],[0,.3]],
    [940,"思考", [0,0,-2.7],[0,0,-3.1],[0,0,-2.2]],
    [690,"讲解", [1,.5,1.5],[.75,-1.15,.7],[.5,.35]],
    [920,"吐槽", [.48,-.4,.7],[-1.85,1.4,-3.4],[-1.92,.65,-3.25],[-1.6,1.15,-2.9],[-.72,.32,-1.3]],
    [1200,"关心", [.56,1.1,0,1.6],[.75,1.46,0,2.3],[.52,1,0,1.5]],
    [680,"开心", [0,.58],[0,-1.68],[0,.64],[0,-.25]],
    [650,"惊讶", [-.25,-.85,-1.65],[-.25,-.85,-1.65],[-.25,-.85,-1.65],[0,.34]],
    [920,"倾听关心讲解", [-.42,.25,-.65,.8],[-1.25,.55,-1.9,1.7],[-1.19,.51,-1.75,1.47]],
    [890,"思考惊讶吐槽开心", [.25,.46,.4],[1.35,-.28,2.65],[1.28,-.26,2.55],[.64,.13,.86]],
    [810,"开心吐槽", [0,.56,-.45],[.2,-.72,.86],[0,.42,-.6],[-.21,-.56,.71],[0,.2]],
    [840,"惊讶讲解思考", [0,-.51],[0,-.51],[-1.3,-.37,-2.35],[-.9,.15,-1.25]],
    // The speaking cel telegraphs the reaction. Hands arrive after the voice.
    [760,"吐槽开心", [.27,.35,.75],[-.14,-.53,-.52],[.18,.21,.34],[-.12,-.24,-.21]],
    [970,"吐槽开心", [.4,-.6,1.45],[.42,-.58,1.48],[.37,.12,1],[.1,-.19,.22]],
    [870,"吐槽", [-.24,-.26,-.34],[1.56,.92,2.22],[1.59,1.02,2.14]],
    [940,"吐槽", [.15,-.55,.55],[-.27,1.54,-1.6],[-.24,.93,-1.25]],
    [980,"吐槽", [-.28,.1,-.57],[-.7,1.86,-2.13],[-.67,1.74,-2.21],[-.42,1.53,-1.4]],
    [790,"开心吐槽", [.23,.41,.56],[-.5,-1.24,-1.55],[.21,.45,.3],[-.21,-.63,-.8]]
  ];
  function motion(pose,id=0,level=2){
    const [duration,,...path]=id?moves[id]:base[pose];
    const gain=level===1?.36:level===3?1.28:1;
    const transform=path.map(([x,y,r=0,z=0])=>
      `translate(${x*gain}%,${y*gain}%) rotate(${r*gain}deg) scale(${1+z*gain/100})`);
    return {duration,transform:["none",...transform,"none"]};
  }
  function routine(value){
    const ids=value?.steps;
    if(!Array.isArray(ids)||ids.length<1||ids.length>4||
       !ids.every(id=>Number.isInteger(id)&&moves[id]))return;
    return ids.map(cue=>({cue,pose:moves[cue][1].slice(0,2),duration:moves[cue][0]}));
  }
  // Hold full hand cels until the mouth is free. Keep a short line readable
  // by letting the last one or two gestures land after the voice.
  function choreograph(sequence,line,at){
    const start=at(0),length=at(line.length)-start;
    const hand=sequence.findIndex(({cue},i)=>i>=sequence.length-2&&i>0&&cue>=12);
    const count=Math.max(1,Math.min(hand<0?sequence.length:hand,Math.floor(length/570)));
    const parts=[{...sequence[0],t:start}];
    const pauses=clauseStarts(line).map(at);
    for(let i=1;i<count;i++){
      const target=start+Math.round(length*i/count);
      const near=pauses.filter(t=>t>=parts.at(-1).t+480&&t<=start+length-(count-i)*480);
      const t=near.reduce((best,t)=>Math.abs(t-target)<Math.min(360,Math.abs(best-target))?t:best,Infinity);
      parts.push({...sequence[i],t:Number.isFinite(t)?t:Math.max(target,parts.at(-1).t+480)});
    }
    return {parts,tail:sequence.slice(parts.length)};
  }
  function plan(m,question,lingering,still){
    if(m.reading||m.used||m.via)return {head:"讲解",final:"讲解",voice:"讲解",cut:0,level:1,action:0};
    const line=m.text??m.line;
    const requested=m.intensity===1||m.intensity===3?m.intensity:2;
    const id=m.action??m.cue;
    // Live direction belongs to the agent. The player still controls motion
    // accessibility, and only cues with an available matching cel can play.
    if(m.agent&&emotions.includes(m.mood)){
      const voice=m.mood;
      const level=still?1:requested;
      const compatible=(id,mood)=>Number.isInteger(id)&&moves[id]?.[1].includes(mood)?id:0;
      const first=compatible(id,voice),action=level>1?first:0;
      const score={voice,level,action,lead:false,head:voice,final:voice,cut:0};
      const sequence=!still&&routine(m.routine);
      if(sequence)return {...score,action:0,head:sequence[0].pose,final:sequence.at(-1).pose,sequence};
      const beats=!still&&Array.isArray(m.beats)&&m.beats.length<=2&&suggestedTurns(unquoted(line),voice,m.beats,line,
        [first,...m.beats.map(b=>compatible(b?.cue,b?.mood))]);
      if(beats){
        if(level===1){delete beats.cues;delete beats.gestures}
        return {...score,...beats,lead:true};
      }
      // A single direction can still land on the second breath. Keep the
      // selected emotion, motion and voice together at the reveal.
      // Leave an unaccented aside to the ordinary speaking gesture.
      const reveal=voice==="惊讶"||voice==="思考"&&m.auto&&/[？?]$/.test(line)||voice==="吐槽"&&action;
      if(level>1&&(reveal||voice==="吐槽")&&line===unquoted(line)){
        const pause=[...line.matchAll(/[，,。…；;]+(?=[\p{L}\p{Nd}]{2})/gu)].at(-1);
        const cut=reveal&&pause&&pause.index>=3?pause.index+pause[0].length:voice==="吐槽"?punchline(line)?.index:0;
        if(cut>=3&&!/[？！?!]/.test(line.slice(0,cut)))
          return {...score,head:voice==="吐槽"&&[9,13,16].includes(action)?"思考":"倾听",cut};
      }
      return score;
    }
    const parts=delivery(line,m.expression||m.mood,question,lingering,m);
    // The player and companion agreed on a name. Keep a simple assent on
    // the face and let the local prop mark it, without a celebratory action.
    const named=parts.restrained&&parts.final==="倾听"&&m.mood==="开心"&&!!sharedName(question,line)?.item;
    const gentle=m.mood===parts.final||m.mood==="倾听"&&parts.final==="关心"||named;
    const limit=parts.quiet||parts.restrained&&!gentle?1:parts.restrained?2:3;
    const lead=!!parts.cut&&(parts.hinted||parts.head==="惊讶");
    const voice=lead?parts.head:parts.final;
    // Keep a corrected line at its natural scale. The extra accent for
    // intensity 3 was chosen for a different emotion.
    const mismatch=emotions.includes(m.mood)&&voice!==m.mood;
    const level=Math.min(requested,limit,mismatch?2:3);
    if(still)return {head:voice,final:voice,voice,cut:0,level:1,action:0};
    const allowed=Number.isInteger(id)&&moves[id]?.[1].includes(voice)&&voice===m.mood;
    const restrained=outcome(line)==="关心"||listeningFace(question)==="关心";
    const action=level>1&&allowed&&(!restrained||voice==="关心"||voice==="倾听")?id:0;
    // Let a dry setup land before the smile. Explicit performance beats,
    // guardrails, quoted dialogue and whispered lines keep their own timing.
    if(action&&level===2&&voice==="吐槽"&&!parts.cut&&!parts.restrained&&line===unquoted(line)){
      const split=/^([^，,。！？!?；;…]{3,})[，,。…；;]+(?=[一-龥A-Za-z0-9]{3})/u.exec(line);
      if(split)return {...parts,head:[9,13,16].includes(action)?"思考":"倾听",cut:split[0].length,voice,lead:false,level,action};
    }
    return {...parts,voice,lead,level,action};
  }
  // Only the measured Hojo pair has a timing model for several pauses.
  // The decoder must still find a breath before changing inflection.
  function voiceCut({cut,head,final},line,tone){
    if(!cut||head===final||line.length>52)return 0;
    const breaks=clauseStarts(line),prefix=beatPunctuation(line).slice(0,cut);
    if(!breaks.includes(cut)||prefix.endsWith("、")||!/^[\p{L}\p{Nd}]/u.test(line.slice(cut)))return 0;
    const measured=tone===104||tone===109;
    if(breaks.length>1)return measured&&/^[\p{Script=Han}，。？！…、,!?；;]+$/u.test(prefix)?cut:0;
    if(!measured&&[head,final].every(m=>m==="倾听"||m==="思考"))return 0;
    return cut;
  }
  // A very short interjection shouldn't flash a third face for a few frames.
  // Each change rides a syllable. The final expression can settle after speech.
  function phrases({head,final,mid,cut,cues},at){
    const start=at(0),parts=[{pose:head,t:start}];
    if(!cut)return parts;
    const turn=Math.max(at(cut),start+(head==="惊讶"?490:260));
    if(mid){
      const t=at(mid.at);
      if(t-start>=480&&turn-t>=520)parts.push({pose:mid.pose,t,...(cues?.[0]&&{cue:cues[0]})});
    }
    // A compressed A-B-A becomes one held look. Repeating A here would
    // start a second shoulder motion and invent a silent alignment point.
    if(parts.at(-1).pose!==final){
      const cue=cues?.at(-1);
      parts.push({pose:final,t:turn,...(cue&&{cue})});
    }
    return parts;
  }
  return {plan,phrases,voiceCut,motion,routine,choreograph,accent:pose=>base[pose][1],slots:moves.length};
})();
