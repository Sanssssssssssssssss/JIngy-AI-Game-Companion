// The order is shared by all atlases. Each anchor is in a 512 px tile.
const poses = ["倾听", "思考", "讲解", "吐槽", "关心", "开心"];
const emotions=[...poses,"惊讶"];
const aliases = {neutral:"倾听", happy:"开心", sad:"关心", angry:"关心",
  curious:"思考", question:"思考", think:"思考", awkward:"吐槽", surprised:"惊讶", surprise:"惊讶"};
const realization=/想通了|恍然大悟|原来如此|我想到了|原来是这样|我懂了|我明白了/;

// Keep UTF-16 positions stable. Dialogue in quotes belongs to the screen.
function unquoted(text=""){
  return text.replace(/「[^」]*」|“[^”]*”|『[^』]*』|‘[^’]*’|"[^"]*"/g,s=>" ".repeat(s.length));
}
// Only paired em dashes outside dialogue count as rests. Keep UTF-16 offsets.
function beatPunctuation(line){
  if(!line.includes("——"))return line;
  const visible=unquoted(line);
  return line.replace(/(?<!—)——(?!—)/gu,(pair,i)=>visible[i]==="—"?"……":pair);
}
const victory=/赢[了啦]|获胜|险胜|打过了|过关了|通关(?:了|啦|成功|[！!。]|$)|拿下了|反杀了|(?:终于|这关)过了|过啦/;
const loss=/输[了啦]|翻车|失败|又死了|打不过|赢不了|过不去|过不了|[没未](?:有|能|算|真|成功|法)?(?:赢|通关|打过|拿下|反杀|通过|成功|过(?!多久|一会|几天))/;
// Only adjacent opposites describe one draw. A new subject or round in
// between (“上局没输，这局没赢”) leaves both results independent.
const tiedRound=/没(?:有)?([赢输])(?:[，,。；;！!]\s*)?(?:但|却|不过|可)?(?:倒也|也|又)?没(?:有)?(?!\1)[赢输][啊呀呢了。！!，,；;]*$/;
const goodNews=/抓到了|太好了|好耶|太棒|做到了|录取了|通过了|搞定了|修好了|成功了|好开心|太开心|恭喜|漂亮[！!]/;
const hypothetical=/如果|假如|要是|万一|等到|等我|能不能|怎么|[吗？?]|[么吧呢][。！!]?$|不一定|下次|还早|说不定|或许|好像|[输赢]了(?:就|的话)/;

// Interpret competitive statements by clause, from the latest result back.
// A later correction can cancel an early success without mentioning “输”.
const opponent=/(?:对面|对手|敌方|敌人|对方|另一队|别队|隔壁队)/;
const resultTerms=/胜|败|领先|落后|冠军|名次|夺冠|淘汰|出局|排名|决赛|第[一二三](?:名|位|[，。！？?!]|$)|冲线|终点|判给|积分|结算/;
const correction=/但|却|结果|其实|最后|反而|后来|接着|反转|改判/;
const sensitive=/不(?:要|用|想|许)|别|先不|停止|少来|禁止/;
const strong=/庆祝|高兴|欢呼|喝彩|笑|取乐|调侃|逗|起哄|玩笑|打趣|吐槽|闹|嘲|挖苦|鼓掌/;
// Interpret a request for space independently of its wording or the requested
// motion. "Don't laugh" and "I can laugh about it now" have different scope.
const declinesHelp=/(?:不用|别|不需要|不要)(?:再|直接|先)?(?:给|告诉|提供)?(?:我|咱们)?(?:讲|说|教)?(?:答案|提示|提醒|线索|解法|打法|攻略)/;
const wantsSpace=/太吵|声音太大|别出声|别打断|(?:想|需要|让我|请|先).{0,8}(?:安静|清静|静一静|静静|独处|一个人|冷静|听完)|安静[地听点一]|轻声|小声|轻点说|声音.{0,3}小/;
const discomfort=/不舒服|不适(?!合|用|应)|恶心|想吐|头晕|难过|难受|扎心|心酸|心情不好|委屈|想哭|害怕|吓得我|紧张|心烦|心疼|落泪|掉眼泪|流泪|撑不住|没力气|没劲/;
// Attribute emotional descriptions to their subject before choosing a reaction.
const thirdPerson=/[他她它]|人物|主角|配角|旁白|角色|演员|镜头|弹幕|评论|字幕/;
function needsComfort(player){
  if(/(?:没|没有).{0,3}(?:力气|精神|精力)|(?:劲|精神|精力|力气).{0,2}没(?:有|了)/.test(player)&&
     /我/.test(player)&&!thirdPerson.test(player))return true;
  return player.split(/[，。！,!?？]/).some(clause=>{
    const feeling=discomfort.exec(clause);
    if(!feeling)return false;
    const before=clause.slice(0,feeling.index),subject=before+feeling[0];
    if(/(?:说|问|写|播报|念).{0,10}$/.test(before)&&!before.includes("我")||
       thirdPerson.test(subject.slice(subject.lastIndexOf("我")+1))||/(?:别|不用|不必|不要)[替为]我$/.test(before))return false;
    // Negation belongs to the feeling only if it precedes it. A negative
    // reason later in the sentence can be exactly why the player is upset.
    return !/(?:没(?:有)?|不)(?:会|再|算|那么|太|怎么|觉得|是|至于|很|感到){0,3}$|别担心/.test(before)
      && !/才怪|已经好了/.test(clause.slice(feeling.index+feeling[0].length));
  });
}
function boundary(text){
  // “要不要一起庆祝” offers a choice. Keep any separate refusal in the clause.
  const speech=unquoted(text).replace(/([要想用])不\1/g,"$1");
  for(const clause of speech.split(/[，,。！？!?；;]/u).reverse()){
    if(/^(他|她|它|角色|主角|队友)/.test(clause))continue;
    if(/尽管|随便笑|一起笑|逗我|夸我|一起欢呼|开得起|缓过来/.test(clause)&&!sensitive.test(clause))return false;
    if(/收一?收|冷静点|认真点|说真的|受不了|听不进|开不起/.test(clause))return true;
    if(/(?<!好|有)不.{0,3}(?:好玩|好笑|有趣)/.test(clause))return true;
    if(strong.test(clause))return sensitive.test(clause);
  }
  return false;
}
// A partial transcript can trigger a gesture before the reply exists. Scope
// the speaker and modality to the event, not to an unrelated follow-up.
const reactionCue=new RegExp([victory,loss,goodNews,/过了(?=[！!。]|$)|夺冠|胜出|拿到第一|反杀|击败|团灭|阵亡/].map(r=>r.source).join("|"));
const attribution=/(?<!我)说(?!不定|实话|真的)|喊|写[道着]|转述|声称|播报|台词|对白|评[：:]|观众/;
const forecast=/猜(?!对|错|中|到)|估计|应该|预测|觉得|看样子|几乎/;
const tentative=/也许|或许|(?<!不)可能(?!性)|大概|好像|似乎|未必|说不定|多半|八成(?=\p{L})|怕是|像是|倒像/u;
const unfinished=new RegExp("(?:"+[attribution,forecast,tentative].map(r=>r.source).join("|")+")[，,]$","u");
function waitingClaim(part,previous="",next=""){
  const at=part.search(reactionCue);
  if(at<0)return "";
  // A comma can separate the attribution from the reported words. A new
  // sentence or a turn in the account gives the floor back to the player.
  const lead=unfinished.test(previous)&&!correction.test(part)?previous.slice(0,-1).trim():"";
  const before=part.slice(0,at),scope=lead+before;
  if(/谁说|难道|怎么会|哪(?:有|能)|是不是|并非|不是|不(?:算|等于|代表|可能)|以为/.test(scope)||
     pendingOutcome.test(part)||pendingOutcome.test(next))return "思考";
  const subject=before.replace(/[把替帮和跟与][他她它]|[他她它][和跟与]我/g,"");
  if(attribution.test(scope)||thirdPerson.test(subject)||/(?:说|喊|写)的[。！？!?]*$/.test(next))return "倾听";
  const soon=/(?:快|马上|将|要|准备|希望|能|会)(?:就|又|要|打)*$/.test(before)&&!/(?:这么|那么|真|很)快$/.test(before);
  if(soon||forecast.test(scope)||tentative.test(scope)||considering.test(scope)||hypothetical.test(part)||
     /才怪|的话|了没[。！!]*$/.test(part)||/猜测|没看清|没看准/.test(next))return "思考";
  return "";
}
function roundResult(text,listening=false){
  const clauses=unquoted(text).split(/(?<=[，,。；;！？!?])|(?=但|却|其实|后来|而是|不(?:代表|等于))/);
  for(let i=clauses.length-1;i>=0;i--){
    const part=clauses[i].trim();
    if(!part)continue;
    if(listening){
      const stance=waitingClaim(part,clauses[i-1],clauses[i+1]);
      if(stance)return stance;
    }
    // Captions and spectator predictions are not a score change for the player.
    if(/^(?:弹幕|评论|旁白|字幕|观众|剧中|视频里|动画里)/.test(part))continue;
    if(tiedRound.test((clauses[i-1]||"")+part))return "";
    const other=opponent.exec(part);
    // A deadline can name a loss without announcing one.
    const gap=/差(?:了|半|一|两|点)(?!点?儿?就)/.test(part);
    const measurement=/(?:相差|差距|误差)|差了?[零一二两三四五六七八九十半0-9.]+(?:秒|分[钟贝]|小时|米|度|克|厘米|毫米)/.test(part);
    const lost=loss.test(part)||gap&&!measurement||/(?:败北|惜败|落败|战败|出局|阵亡|团灭|归零|清零|躺了|倒下了)(?![之以]?前)/.test(part);
    const won=victory.test(part)||/夺冠|胜出|获胜|拿到第一|^我?(?:过了\s*)+[！!。]?$/.test(part);
    const award=/(?:判给|颁给|归属|归了|让给|送给)/.test(part)&&/(?:分|奖|胜利|冠军|名次|第一)/.test(part);
    const passive=/被|让/.test(part)&&/击败|反杀|淘汰|打败|打倒/.test(part);
    if(!lost&&!won&&!award&&!passive&&!/赢|过关|通关|过了|拿下|反杀|通过|成功|过啦/.test(part)){
      if(correction.test(part)&&i>0&&victory.test(clauses[i-1]))return "思考";
      continue;
    }
    if((hypothetical.test(part)&&!/^.*[输赢]了就(?:别|不|算)/.test(part))||text.includes("押")&&/[输赢]了\p{L}{2}/u.test(part)||
      /(?:不会|别|避免|防止|可能|差点儿?)翻车/.test(part))return "思考";
    if(/^(?:他|她|它|主角|队友)|的是[他她它]/.test(part))continue;
    if(!lost&&!won&&!award&&!passive)continue;
    if(/不算|不是|不能|不可能|以为|才怪|算不上|差一?[步点]/.test(part))return won?"关心":"思考";
    if(award){
      if(other)return "关心";
      if(/我|咱|你/.test(part))return "开心";
      return "思考";
    }
    const actor=other&&!/[把将]/.test(part.slice(0,other.index));
    if(passive)return actor&&other.index<part.search(/被|让/)?"开心":"关心";
    if(actor&&/没赢/.test(part))continue;
    return (actor?!lost:lost)?"关心":"开心";
  }
  return "";
}
// Props use an empty string for both a clear win and an unrelated line.
function outcome(text){
  const result=roundResult(text);
  return result==="开心"?"":result;
}
function expression(line,tag="",listening=false){
  if(emotions.includes(tag))return tag;
  if(Object.hasOwn(aliases,tag))return aliases[tag];
  const result=roundResult(line,listening);
  if(result)return result;
  const text=unquoted(line).trim().split(/但是|不过[，,]|结果却|其实|后来/).at(-1).trim();
  if(/^(?:要是|如果|假如|等我|要怎么|怎么才|能不能)|(?:了吗|了没|了么|了嘛)[。？?]?$/.test(text))return "思考";
  if(/没(?:有)?(?:抓到|考过|修好|搞定|做到)|不开心|可惜|难受|委屈|好累|累死|心烦|烦死|崩溃|好疼|歇会|别急|没关系|不想打了/.test(text))return "关心";
  if(!listening&&/^(?:诶|欸|啊|咦|哈)[?？!！]|[?？][!！]$/.test(text))return "惊讶";
  if(goodNews.test(text))return "开心";
  if(/差一点|还差点/.test(text))return "关心";
  if(!listening&&/^(?:好吧|说好|我没笑|又来这套|噗|嘿嘿|瞧你|你猜|我可没)|我才没|我就知道|明明说|谁说|嘴硬|你管这|不是说好|才不|还装|装傻|这谁顶得住/.test(text))return "吐槽";
  if(!listening&&(realization.test(text)||/^(?:原来|怪不得|难怪|所以|你看这)/.test(text))&&!/[?？]$/.test(text))return "讲解";
  if(/^(?:咦|等等|我猜|我看看|奇怪|不对劲|不会吧|真的假的|说不定|也许|大概|估计|搞不好|八成|应该是|多半|像是)|[?？]|怎么|为什么|要不要|能不能|让我想|好像|等一下|等会|等一等|我想想/.test(text))return "思考";
  if(!listening&&/试试|你看|先把|先去|按住|按下|往左|往右|弱[雷暗火冰]|用[雷火]|一环|三环|吸壶|第一步|^(?:先|手动|可以|你再)?(?:翻一|找一|试一|搜一|点开|打开|选中)/.test(text))return "讲解";
  return "倾听";
}
// A dry answer to the player's joke can be shorter than the setup. Require
// both sides of the exchange before giving an ordinary "像啊" a knowing look.
function banter(query,line){
  if(/你(?:要是|万一|真)?输了|敢不敢赌|打个赌/.test(query))
    return /谁输谁赢|还不一定|走着瞧|谁怕谁|我才不会输/.test(line);
  return /约会|约[他她]|暗恋|告白|表白|喜欢[他她]|吃醋|心虚|嘴硬|装傻|偷笑/.test(query)
    &&/^(?:那还用[说问]|这还用[说问]|那不就是|可不|对呀|对啊|像[啊呀是]|是啊|八成|多半|我看[像是]|明摆着|有点像)/.test(line)
    &&!/不是|不一定|不像|不敢|别闹|说不准|没看清/.test(line);
}
// Let a player asking for quiet company keep the floor. A character on the
// game screen being tired, or a player saying they are not tired, is different.
function quietCompany(text){
  if(/(?:别|不用|不要|不需要)陪|不想.{0,3}陪/.test(text))return false;
  if(/^(?:小鲸[，,]?\s*)?(?:能不能|能|可以|来|就|请|你|我想你|我想让你)?(?:陪陪我|陪着我|陪我一会儿?)(?:吧|嘛|吗|呀|好不好)?[，。？?！!…]*$/.test(text))return true;
  // Stuck but still solving it herself. Don't turn this into a guide cue.
  if(/^(?:我|这关)?(?:又|还|老是|一直)?(?:卡(?:在|住|这|那|了)|过不去|打不过)/.test(text)
     &&/(?:别|不用|不要|先不).{0,5}(?:提示|攻略|剧透|答案|告诉我)|我自己(?:试|推|想)/.test(text))return true;
  return /(?:陪陪?我|陪着我|咱俩|咱们)(?:安静地?)?(?:坐|待|呆|缓|靠|歇)(?:一?会|着|一下)|(?:^|[，。！？,!? ]|我)(?:今天|现在|玩得|打得)?(?:有一?点|挺|好|真的?)累(?:了|[啊呀，。！？,!? ]|$)/.test(text)
    &&!/不累|不想歇|缓过来了/.test(text);
}
function spaceRequested(player){
  // A later request for help can qualify a refusal ("don't solve it, just tell me where to look").
  const refusal=declinesHelp.exec(player);
  return wantsSpace.test(player)||!!refusal&&
    !/[，。；,;].{0,6}(?:能不能|能否|可以|只要|只需|还是|请|告诉我|帮我|给我|但).{0,8}(?:指|教|说|给|讲|告诉|帮|提示|怎么|哪里|哪个)/.test(player.slice(refusal.index+refusal[0].length));
}
// A reaction reported about a friend or a character isn't an invitation
// to laugh. A change of heart in the same breath wins over the laugh.
function laughingAlong(player){
  return !discomfort.test(player)&&!/(?:其实|但是|可我|开不起|笑不出|不好笑|[说喊写]我笑)/.test(player)&&
    /^(?:[啊哎噗嘿]+[，, ]*)?哈{2,}|(?:把我|给我|我都|我真)笑(?:死|喷|岔|出|疯|到|得)|^笑死我/.test(player);
}
function caughtOffGuard(player){
  if(/(?:要是|假如|如果|可能|好像|听说|据说|你猜|[？?])/.test(player))return false;
  return /(?:居然|竟然|没想到|想不到|怎么会).+|^(?:噢哟|哦哟|嚯|哇塞|哇哦|哎哟|嗬|噢|诶|咦|哇)[，！,!]/.test(player);
}
function invites(player){
  if(/不用|别|不要|不许|不想/.test(player))return false;
  return player.split(/[，,。！!]/).some(part=>{
    const q=part.trim();
    if(/^(?:那|现在|该)?(?:轮到你|换你|你来)(?:当|扮|演|评)/.test(q))return true;
    if(/^(?:选|挑|编|写|想|起|取)一?个.+(?:吧|呗|给我)/.test(q))return true;
    if(attribution.test(q)||/^(?:他|她|它|别人)/.test(q))return false;
    return /(?:^(?:那|请|小鲸|你)?(?:你来|帮我|替我|给)|你[帮给])[^?？]{0,10}(?:选|挑|写|[起取]个?名|扮|演|编|配|发个奖|想个|来一[句段])/.test(q);
  });
}
function listeningFace(text){
  const player=unquoted(text);
  if(/(?:笑|乐|开心).{0,14}(?:现在|这会儿|突然|反而)(?:怎么|竟然|却|觉得|心里|又|有点|有些){0,4}酸(?:了|酸的|起来)?[。？！!?…]*$/.test(player)&&
     !/(?:吃|喝|柠檬|味|腿|手|胳膊|肩|牙|嘴)/.test(player))return "关心";
  if(boundary(player)||quietCompany(player)||needsComfort(player)||/我好烦|真烦|玩不下去|心里堵|(?:我|有点|好|很)慌/.test(player))
    return "关心";
  if(spaceRequested(player))return "倾听";
  if(/(?:我|咱们?).{0,15}(?:全|都|全都|全部)(?:没了|丢了|白费了|泡汤了)/.test(player)&&
     !/他们|对方|对面|敌人|还好|幸好|太好了|吗|[?？]/.test(player))return "关心";
  if(discomfort.test(player))
    return /[?？]|怎么|为什么/.test(player)?"思考":"倾听";
  return expression(player,"",true);
}
// A quoted line is evidence, not the player's present mood or a command.
function playerAside(text){
  return text.replace(/^(?:画面里|你说|我说)[「“].{1,180}[」”][，,]/,"");
}
// Recognition is about the exchange, not the model mentioning a name. Keep
// no new memory here. The agent already owns recall across turns and games.
function sharedName(query,line){
  // A playful tag question can follow a confident answer. The answer still
  // has to name who coined it, without guessing or admitting a memory gap.
  const answer=line.replace(/[，。！,!]\s*(?:你忘(?:了|啦)|还用问)[？?]$/u,"");
  if(!query||/[?？]|记错|记不|忘了|不记得|想不起来|不知道|没记|没听|不叫|不对|别叫|才不|可能|好像|大概|不确定|应该是/.test(answer))return;
  const naming=query.replace(/[，,。]\s*(?:帮我)?记[住下好着][哦哈啊呀吧啦。！!]*$/u,"");
  const give=/(?:就叫|叫作|改叫|[取起改]名(?:叫|为)?|(?:队名|绰号|外号|代号)(?:是|叫)|(?:咱俩|我们|咱们|以后)叫)[「“『]?([\p{Script=Han}A-Za-z0-9]{2,9}?)[」”』]?(?:吧|啦|哦|了)?[。！!]*$/u.exec(naming);
  if(give&&!/不叫|不要|别叫|不许|叫什么|叫啥/.test(query)){
    const at=line.indexOf(give[1]);
    if(at>=0)return {at,item:[null,"treats",7]};
  }
  if(/(?:刚才|上回|上次|还记得|之前).{0,16}(?:叫什么|叫啥|队名|绰号|外号|代号)|(?:叫[它他她]?(?:什么|啥)|名字|队名|绰号|外号|代号).{0,5}(?:来着|还记得)/.test(query)
     &&/你.{0,5}(?:起|取|叫|说|定)的|我(?:刚|之前|给它)?(?:起|取)的|记得[啊呀，,]|当然记得|记着呢|忘不了|忘不掉|哪能忘|刚.{0,3}问过/.test(answer))
    return {id:answer!==line||/问过/.test(answer)?"glimmer":"keepsake",at:0};
}
// Look for the moment she gives in, not a hypothetical or someone else's loss.
function concession(line){
  if(/如果|要是|假如|[？?]|(?:别|不|没).{0,4}(?:认栽|认输|举白旗|押错)/.test(line))return null;
  return /我认栽|我认输|我举白旗|我押错了|算我输|愿赌服输|认栽认栽|([一-鿿]{1,4})就\1(?:[嘛呗啦啊]?[。！…!]|$)/.exec(line);
}
// A playful comparison carries its own pause. Let the setup breathe before
// changing expression. Never act out comparisons of scores, stats or items.
function punchline(line){
  if(/[0-9%％]|属性|伤害|装备|等级|数值|如果|假如|要是|[「“]|(?:刚才|上回|之前|原来|昨天).{0,4}(?:一样|似的)/.test(line))return;
  return /比[^，。！？]{1,10}(?:还|都|多了)|(?:跟|像)[^，。！？]{2,11}(?:似的|一样)|(?:得|看着|长得)(?:好)?像.{2,8}[，。]/u.exec(line);
}
// The question alone is enough for a waiting pose. A narrated change needs
// two time anchors in the reply. Hold the accent until the second event.
function sceneChange(query,line){
  if(!query||/[「“？?]|不知道|说不准|没看清|记不清|好像|应该|没(?:什么|有)?变|没动|一样|如果|可能/.test(line))return;
  const recap=/剧情|故事|过程|发生(?:过|了)?什|这一路|回顾|复盘|捋一捋/.test(query);
  const compare=/(?:刚才|之前|前面|上回|刚刚).{0,9}(?:不同|不一样|变化|变了|区别|比)|(?:变化|区别|变了|比).{0,8}(?:上回|之前|前面|刚才|刚刚)/.test(query);
  if(!recap&&!compare)return;
  const first=/(?:开头|起初|一开始|开局|最早|刚才|刚刚|刚看|先是|先|之前|原先|前面|上回).{2,35}?[，。,…！!]/u.exec(line);
  if(!first)return;
  const from=first.index+first[0].length;
  const next=/(?:现在|这会儿?|如今|转眼|接着|后来|然后|结果|再后来|随后).{2}/u.exec(line.slice(from));
  if(next)return {id:recap?"paperVoyage":"finder",at:from+next.index};
}
// A suggestion names the first character of the next phrase. Validate the
// entire sequence before using it, so one bad offset cannot shift a later cue.
function suggestedTurns(text,head,beats,line=text,motions=[]){
  if(!emotions.includes(head)||!Array.isArray(beats)||!beats.length||beats.length>2)return;
  const pauses=beatPunctuation(text);
  const gestures=[],cues=[];
  let final=head,cut=0,last=0,mid;
  for(const [i,beat] of beats.entries()){
    if(!beat||Object.keys(beat).length!==(Object.hasOwn(beat,"cue")?3:2))return;
    const {word,mood}=beat;
    let at=beat.at;
    // Web previews can take the raw model output. Android sends validated offsets.
    if(typeof word==="string"){
      at=line.indexOf(word);
      if(!word.length||[...word].length>12||at!==line.lastIndexOf(word)||!text.startsWith(word,at))return;
    }
    if(!emotions.includes(mood)||!Number.isInteger(at)||at<=last||at>=text.length||
       !/[，。！？…；,!?;]/.test(pauses[at-1])||!/^[\p{L}\p{Nd}]/u.test(text.slice(at))||
       !/[\p{L}\p{Nd}]/u.test(text.slice(last,at)))return;
    last=at;
    const cue=motions[i+1];
    // A change of gesture alone is not a new voice or face anchor.
    if(mood===final){
      if(!cue||cue===motions[i])return;
      gestures.push({at,pose:mood,cue});
      continue;
    }
    cues.push(cue);
    if(cut)mid={at:cut,pose:final};
    cut=at;
    final=mood;
  }
  return {head,final,cut,...(mid&&{mid}),hinted:true,
    ...(cues.some(Boolean)&&{cues}),...(gestures.length&&{gestures})};
}
// Strong evidence from the utterance can correct a single noisy tag. A
// rhetorical question is not a request to read out a fact. In ambiguous
// cases the model still has the conversation, while we see just this turn.
const asksForFact=/谁|哪(?!怕|有|能|知道)|多少|几[个次位名秒分米度张段步层页种]|什么|为啥|为什么|干嘛|意思|区别|怎么用/;
const quantity=/[零一二两三四五六七八九十几半\d.]+(?:秒|分|米|度|克|次|步|层|个|张|页|天|岁|点|段|小时|元|块钱|角钱)/;
const reporting=/说[的过他她]|喊的|台词|对白|字幕|写[的着]|文字|原话/;
const pendingOutcome=/(?:还没|尚未|没有|等).{0,5}(?:确定|结算|公布|揭晓|宣布|确认|判定)|(?:结算|结果|胜负|比赛|答案).{0,3}(?:还没|未定|待定)/;
const surpriseVoice=/^(?:诶|欸|啊|咦|哈|哇|什么)[？！!?]|[?？][!！]|[!！][?？]/;
const delighted=/^(?:太好|好[棒耶]|(?:真|太)棒|太厉害|好厉害|恭喜|漂亮[！!])|(?:终于|总算|成功|破纪录).*[！!啦]/;
const considering=/^(?:让我|我(?:先|来|再)?)(?:想想|看看|算算|捋捋|想一想|琢磨|猜(?!对|错|中|到))|会不会|说不准|不一定|不确定|没看清/;
const motive=/[他她它].{0,6}(?:想|怕|以为|觉得|希望|担心|打算|愿意|故意)/;
const ribbing=/^(?:谁说(?!的)|(?:这|那)(?:也叫|哪[是叫])|你管这|还装|我才[不没]|我可没)|嘴硬|装傻|明明说/;
const assent=/^(?:嗯+|哦+|好|行|知道|明白|收到|在|我在|我听|听|记住)[啊哦呢呀啦的了着]*(?:[。…，,]+|$)\s*/;
// “Who goes first?” can invite a volunteer or ask about an earlier turn.
// Keep the model's playful delivery only when she actually joins in now.
const choice=/^(?:就|更|想|会|来|先|还是|打算)?(?:押|猜|选|挑|投|站(?!在|着|住|起)|支持)(?!的|了|过|对|错|中|到)/;
function takingPart(player,text,quoted){
  if(quoted||reporting.test(player)||quantity.test(text)||/刚才|之前|上次|来着|还记得|多少|价[格钱]|报价|数字|规则|复述|读一下/.test(player))return false;
  const answer=text.replace(assent,"").replace(/^那/,"");
  if(!answer.startsWith("我"))return false;
  if(/谁先/.test(player)&&/^我先(?:来|上|试|说|猜|选)(?:[，,。！!…—]|$)/.test(answer))return true;
  return choice.test(answer.slice(1))&&player.split("你").slice(1).some(part=>choice.test(part));
}
function yieldsFloor(text){
  text=text.trim();
  if(!text)return false;
  const body=text.replace(assent,"");
  if(!body)return true;
  // Restrict permission to a bare verb. Advice adds an object or a step.
  return /^(?:你|您)?(?:(?:先|慢慢|尽管)?[听读看说讲念]|(?:接着|继续)[听读看说讲念]?)[吧呀啊呢着]*[。…]*$/.test(body)||
    /^(?:那|就)?我(?:就|会)?(?:在.{0,3})?(?:等着?你|听着?|陪你(?:看|听|读|念))[呢呀吧着]*[。…]*$/.test(body);
}
// Identify a change of stance within a clause. Ordinary descriptions and
// lists have no cue. The model can still supply intent when the wording is dry.
function clauseCue(text,tag){
  if(surpriseVoice.test(text)||/(?:居然|竟然|没想到).+[？！!?]/.test(text)&&!/如果|假如|要是/.test(text))return "惊讶";
  if(ribbing.test(text))return "吐槽";
  // A fanciful explanation can open with a hedge. A real question or a
  // reading of someone's intentions lends the hedge more weight.
  if(considering.test(text)||motive.test(text)&&text.includes("是不是")||
    tentative.test(text)&&(tag!=="吐槽"||/[?？]|[吧呢]。?$/.test(text)||motive.test(text)))return "思考";
  if(/[？?]$/.test(text))return "";
  if(/^(?:别(?:着?急|担心|勉强)|不着急|没关系|辛苦了|抱抱你|先歇一?会)/.test(text))return "关心";
  if(yieldsFloor(text))return "倾听";
  if(realization.test(text)||/^(?:原来|怪不得|难怪|所以|因为)/.test(text))return "讲解";
  if(delighted.test(text)||/(?:^|我|咱们)(?:也|真是)?(?:好|真|太|很)开心/.test(text))return "开心";
  return "";
}
function replyTone(player,text,tag,quoted){
  const uncertain=/[？?]$|(?:可能|说不准|也许|好像|没看清|不确定|会不会)/.test(text);
  const report=quoted||reporting.test(player);
  const factual=asksForFact.test(player)||report&&/是不是|[吗么][？?]?$/.test(player);
  const inferred=expression(text);
  if(roundResult(text)==="开心")return "开心";
  if(/^(?:让我|我先|我来)(?:想|看|听|找|查|捋)/.test(text))return "思考";
  if(/^哈{2,}|^噗[哈嗤]/.test(text))return "吐槽";
  if(!uncertain&&["开心","吐槽","思考"].includes(tag)&&takingPart(player,text,quoted))return tag;
  const cue=clauseCue(text,tag);
  if(cue&&cue!=="讲解")return cue;
  if(pendingOutcome.test(text))return "思考";
  if(tentative.test(text)&&/[吗么][？?]?$/.test(player))return "思考";
  if(/(?:为啥|为什么|会不会|什么用意|怎么想)/.test(player)&&!/[？?].+/.test(player)&&
     (tentative.test(text)||/[吧呢][。？?]?$/.test(text))&&!ribbing.test(text))return "思考";
  if(/^谢|多谢|谢谢/.test(player)&&/记得|记着|没忘|忘不了/.test(text)&&!/[!！?？]/.test(text))return "倾听";
  if(!uncertain&&/啦[！!]$/.test(text)&&/啦[！!]$/.test(player))return "开心";
  // A laugh can be either shared joy or a tease. Preserve that distinction.
  const playful=tag==="开心"||tag==="吐槽";
  // An account of what happened can contain the same verb as a walkthrough.
  if(/哈{2,}|笑死|好笑/.test(player)&&/了[。！!]*$/.test(text)&&!factual&&!/[?？]/.test(player)&&
     !/你(?:先|再|要|得)|试试|按住/.test(text)&&!["关心","开心"].includes(inferred))return "吐槽";
  if(tag==="吐槽"&&!player&&/^(?:原来|怪不得|难怪)/.test(text))return "";
  if(inferred==="讲解"||!playful&&(inferred==="开心"||inferred==="吐槽"))return inferred;
  // A rhetorical question or a joke at her own expense need not turn into
  // an explanation. Keep explicit requests for numbers, quotes and rules.
  if(tag==="吐槽"&&!report&&!quantity.test(text)&&!/(?:数字|规则|真的|怎么用|请问|多少|复述|读一下)/.test(player)&&
     (/[啊呀呢嘛][，,。…].{2}/.test(player)||/我自己|是小鲸|我这张嘴/.test(text)||
      /[，。](?:那|这).{0,4}(?:算|也叫|还叫).+[？?]$/.test(text)))return "";
  if(uncertain&&(text.includes("猜")||tag==="吐槽"&&inferred==="思考"&&/怎么|为什么|谁|哪|什么|多少|几|[？?]$/.test(player)))return "思考";
  if(!uncertain&&!/[!！]/.test(text)&&
    /^(?:我|咱们?)?(?:听|看|等|在)[着你呢]|(?:慢慢|接着|继续|尽管).{0,4}(?:说|聊|讲|看|听)|我.{0,3}(?:听|等)着|我在听/.test(text))return "倾听";
  if(uncertain&&(tag==="讲解"||tag==="开心"||report&&tag==="惊讶"))return "思考";
  if(factual&&!uncertain&&!/[!！]|[吧呗][。！!]*$/.test(text)&&!sharedName(player,text)&&
    !/好笑|哈哈|幽默|逗|调侃|玩笑|吐槽|打趣|猜/.test(player)&&
    (report||quantity.test(text)||/^(?:这|那|它|他|她|因为|就是|从|在)|是|表示|代表|写着|用[来于]|的。?$/.test(text)))return "讲解";
  return "";
}
// A request for space outranks even an explicit series of emotional beats.
function guardExpression(player,text,tag,quoted,lingering){
  const heard=listeningFace(player);
  if(lingering||heard==="关心")return "关心";
  if(!quoted&&/(?:^|[，。])(?:慢[点些慢]|再来|歇一?会|晚[点些]|想哭|不想说).{0,6}(?:没关系|没事|也行|我陪)|我陪着你|换我也.{0,3}(?:舍不得|会难受|心疼)/.test(text))return "关心";
  if(spaceRequested(player))return "倾听";
  // Acknowledge a correction without turning it into an award or a taunt.
  if(!/[!！?？]/.test(text)&&!surpriseVoice.test(text)){
    if(/(?:记住|记下|说错|写错|更正|改成|改叫|别再叫)/.test(player)&&assent.test(text)&&
       !/庆祝|太好|喜欢|谢谢|好耶/.test(text))return "倾听";
    if(/^(?:是我|我又|我刚才|怪我|抱歉|对不起).{0,5}(?:多嘴|说错|误会|弄错|打断|听错|记错)/.test(text))return "倾听";
  }
  // A later smile can answer a serious opening. Validate that beat against
  // the whole outcome below, not as if it described the opening words.
  if(tag!=="开心")return "";
  // Question punctuation alone includes opinions, invitations and jokes.
  const invited=/(?:替|帮|给).{0,6}(?:圆个?场|圆一|配个?音|想个|取个|起个|演一|颁|发个奖|编个)/.test(player);
  const opinion=invited||/觉得|认为|猜|想法|意见|好不好|要不要|怎么样|[吧呢呗][？?]?$/.test(player);
  const fact=asksForFact.test(player)||!opinion&&/啥|哪|怎么|[？?]$|[吗没么嘛]。?$|是不是/.test(player);
  const result=roundResult(text);
  if(result==="开心")return "";
  if(quoted&&/文字|选项|标题|对白|台词|观众|弹幕|字幕|写|说/.test(text+player))return "讲解";
  if(boundary(text)||/假设|预演|模拟|才有机会/.test(text))return "思考";
  if(pendingOutcome.test(text))return "思考";
  if(/尚未|还没/.test(text))return fact&&!result&&!/[？?]/.test(text)?"讲解":"思考";
  if(result||heard==="开心"||/夸[夸奖我]|欢呼|喝彩|鼓掌|加油/.test(player))return "";
  if(resultTerms.test(text+player)&&!delighted.test(text))return "倾听";
  const contrast=/没|未|并非|不[是能行许算]|只有|只是|只剩|可惜|反倒|错了|还差|而已|倒是|却|不过|但是|才有/.test(text);
  const good=/好[耶棒呀哇]|真棒|太好|顺利|成了|成功|破纪录|终于|漂亮|太厉害|赚|厉害|恭喜|[！!]/.test(text);
  const progress=/(?:到|齐|成|好|满|亮|开|住|够|通|升|解锁|发现)[了啦喽]/.test(text);
  if(fact&&(contrast||!(good||progress)||/谁/.test(player)&&!/[！!]/.test(text))&&!sharedName(player,text)&&!takingPart(player,text,quoted))
    return replyTone(player,text,tag,quoted)||"讲解";
  return "";
}
// A reply can begin as an observation, pass through a guess and end with
// a discovery. Anchor the changes to spoken words, keeping the original
// UTF-16 indices even when unquoted() left spaces in the middle of a line.
function localTurns(text,tag){
  if(!/[，。！？…；,!?;]./u.test(text))return;
  const clauses=[...text.matchAll(/[^，。！？…；,!?;]+[，。！？…；,!?;]*/gu)]
    .filter(m=>/[\p{L}\p{Nd}]/u.test(m[0]));
  if(clauses.length<2)return;
  const poses=[];
  for(const [i,m] of clauses.entries()){
    const words=m[0].trimStart(),at=m.index+m[0].length-words.length;
    let pose=clauseCue(words,tag);
    // A short acknowledgement can reinforce the preceding expression.
    if(i&&pose==="倾听"&&!words.replace(assent,""))continue;
    // A dry punchline or conjecture often has no standalone emotional
    // words. Follow the model only if the grammar also signals a turn.
    if(!pose&&i===clauses.length-1&&poses.length===1&&poses[0].pose==="倾听"){
      if(tag==="吐槽"&&/倒是|还挺|[可才]不|连.+都|笑死|就得|明明/.test(words))pose=tag;
      if(tag==="思考"&&(motive.test(words)||/看来|推测|说不定|吧[。？?]?$/.test(words)))pose=tag;
    }
    if(!i)pose=pose||expression(words);
    if(pose&&pose!==poses.at(-1)?.pose)poses.push({at,pose});
  }
  if(poses.length<2)return;
  const head=poses[0].pose,{at:cut,pose:final}=poses.at(-1);
  if(cut<3||head==="惊讶")return;
  const mid=poses.length>2&&poses.at(-2);
  if(mid&&mid.pose!==head&&mid.at>=3)return {head,mid,final,cut};
  if(head!==final)return {head,final,cut};
}
function delivery(line,tag,question="",lingering=false,performanceHint){
  // Listening, speech and props share the same reading of a reversal. A
  // player asking for company overrides even a perfectly formed model hint.
  const text=unquoted(line);
  const player=unquoted(question);
  const beats=performanceHint?.beats;
  const requested=suggestedTurns(text,tag,beats,line);
  const guard=guardExpression(player,text,tag,text!==line,lingering);
  if(guard){
    // Refusing a solution while still trying allows quiet company. A request
    // for silence or a limit on joking always takes priority over gestures.
    const quiet=boundary(player)||spaceRequested(player)&&(wantsSpace.test(player)||!quietCompany(player));
    return {head:guard,final:guard,cut:0,restrained:true,quiet};
  }
  // A companion conceding a prediction can laugh at herself. Resolve an
  // actual setback or a request for comfort before using the playful beat.
  const ownGuess=tag==="吐槽"&&/猜|押|打赌|赌约|预测/.test(player)&&concession(text)&&
    /我(?:赌|押|猜)输了/.test(text)&&!outcome(text.replace(/我(?:赌|押|猜)输了/g,""));
  const result=ownGuess?"":roundResult(text);
  const risk=result==="开心"?"":result;
  if(requested&&!risk)return requested;
  // A backchannel without any new content isn't an explanation.
  if(!risk&&assent.test(text)&&/^(?:原来|所以|就)?是?(?:这|那)(?:样|么一?回事)[啊呀呢哦。…]*$/.test(text.replace(assent,"")))
    return {head:"倾听",final:"倾听",cut:0};
  if(!result&&!ownGuess){
    // Echo a surprising observation before speculating about its cause.
    // The repeated words must belong to the player, not a quoted caption.
    if(tag==="惊讶"&&line===text&&!hypothetical.test(player)&&!reporting.test(player)&&
       !attribution.test(player)&&!forecast.test(player)&&!tentative.test(player)){
      const echo=/^([^，,。！？!?；;…]{2,})[？！!?]+\s*(?=\p{L})/u.exec(text);
      if(echo&&player.includes(echo[1])&&!quantity.test(echo[1])&&clauseCue(text.slice(echo[0].length),tag)==="思考")
        return {head:tag,final:"思考",cut:echo[0].length};
    }
    const local=localTurns(text,tag);
    if(local)return local;
  }

  const tail=text.match(/[^。！？!?]+[。！？!?]*/gu)?.at(-1)||text;
  const tone=!risk&&replyTone(player,text,tag,text!==line);
  const mood=tone||expression(text,tag);
  const last=expression(tail.split(/[，,]/u).at(-1));
  const inferred=last==="倾听"?expression(tail):last;
  const joking=ownGuess||!risk&&(banter(question,line)||sharedName(question,line)?.id==="glimmer")&&["倾听","思考","吐槽","开心"].includes(mood);
  const target=joking?"吐槽":!tone&&mood==="倾听"?inferred:mood;
  const final=risk&&["开心","惊讶","吐槽"].includes(target)?risk:target;
  const simple={head:final,final,cut:0};
  if(risk)return simple;
  line=text;
  if(final==="惊讶"){
    // A reaction on the first syllable can soften. A delayed reveal waits for
    // the second breath. Neither branch needs a second sticker or cut-in.
    // A recap may have several ordinary clauses before the first reversal.
    // Avoid reacting to the first comma in "等一下，… 。怎么…？".
    const reveal=/[。…；，,]+(?=(?:怎么|居然|竟然|没想到|又是|难道)[^，。！？!?]{1,18}[！？!?])/u.exec(line);
    const pause=reveal&&reveal.index>=3&&!/[？！!?「“]/.test(line.slice(0,reveal.index))
      ?reveal:/[？！。…!?；，,]+/u.exec(line);
    if(!pause)return simple;
    const cut=pause.index+pause[0].length, rest=line.slice(cut).trim();
    if(pause.index===0||rest.length<2)return simple;
    const lead=line.slice(0,cut);
    if(pause.index>=3&&!/[？！!?]/.test(lead)&&/…|[？!！]|居然|竟然|怎么|又是/.test(pause[0]+rest))
      return {head:expression(lead),final,cut};
    const next=expression(rest);
    const emphatic=surpriseVoice.test(lead)&&next==="思考"&&/[？?]$/.test(rest);
    return next==="惊讶"||next==="倾听"||emphatic||/[！!]$/.test(rest)?simple:{head:final,final:next,cut};
  }
  if(final==="吐槽"){
    const give=concession(line);
    if(give?.index>=3&&/[，。…！!,]$/.test(line.slice(0,give.index)))
      return {head:"思考",final,cut:give.index};
    const comparison=punchline(line);
    if(comparison?.index>=3)return {head:"倾听",final,cut:comparison.index};
  }
  if(line.length<6)return simple;
  if(final==="讲解"){
    const insight=realization.exec(line);
    if(insight&&expression(line.slice(0,insight.index))==="思考")
      return {head:"思考",final,cut:stress(insight)};
  }
  // The face should not give away a punchline while the voice is still being made.
  const clauses=[...line.matchAll(/[？！。…!?；，,]+/gu)];
  const from=clauses.length?clauses[0].index+clauses[0][0].length:0;
  for(const match of clauses.reverse()){
    const cut=match.index+match[0].length;
    const a=line.slice(0,cut), b=line.slice(cut);
    if(a.length<3||b.length<3)continue;
    const comma=/^[，,]$/.test(match[0]);
    const head=expression(a);
    if(comma&&!joking&&last==="倾听"&&head!=="思考"&&!/^(可|但|原来|等等|结果|居然|啊|你竟|不过|没想到)/.test(b))continue;
    // A distinct discovery between two reactions can carry a third pose.
    // Ordinary lists and neutral bridge clauses don't change the picture.
    if(from>=3&&match.index-from>=3){
      const start=expression(line.slice(0,from)), middle=expression(line.slice(from,cut));
      if(middle!==start&&middle!==final&&/思考|讲解|吐槽/.test(middle))
        return {head:start,mid:{at:from,pose:middle},final,cut};
    }
    if(head===final)continue;
    if(comma||head!=="倾听"||/开心|吐槽|关心/.test(final)||/^(原来|等等|可|但|结果|却)/.test(b))
      return {head,final,cut};
  }
  return simple;
}
// In “我懂了” or “我想到了”, the verb carries the change of thought.
function stress(match){
  return match.index+Number(match[0].startsWith("我"));
}
