let nativePort = null, reconnectTimer = null, reconnectAttempts = 0;
const MAX_RECONNECT_ATTEMPTS = 5;
function scheduleReconnect() {
  if (reconnectTimer || reconnectAttempts >= MAX_RECONNECT_ATTEMPTS) return;
  reconnectTimer = setTimeout(() => { reconnectTimer = null; connectNative(); },
    Math.min(5000,250 * (2 ** reconnectAttempts++)));
}
function sendUnavailable(message) {
  try { nativePort.postMessage({type:"unavailable",requestId:message.requestId,url:location.href}); } catch (_) {}
}
function visible(el) {
  if (!el || el.disabled || el.getAttribute("aria-disabled") === "true") return false;
  const style=getComputedStyle(el), rect=el.getBoundingClientRect();
  return style.display!=="none" && style.visibility!=="hidden" && Number(style.opacity)!==0 && rect.width>0 && rect.height>0;
}
function sensitiveField(el) {
  return /password|token|secret|cvv|cvc|cc-(number|csc|exp|name|type)|card.?number|credit.?card|one-time-code|verification|auth.?code|security.?code|passcode|pin.?code|mfa|2fa|otp|authenticator/i
    .test([el.name,el.id,el.autocomplete,el.getAttribute("aria-label"),el.getAttribute("placeholder")].join(" "));
}
function fieldLabel(el) {
  const labels=el.labels?Array.from(el.labels).map(x=>(x.innerText||"").trim()).filter(Boolean).join(" "):"";
  return labels || el.getAttribute("aria-label") || el.getAttribute("placeholder") || el.name || el.id || "";
}
function extractPageText() {
  const body=document.body?document.body.innerText:"";
  const fields=Array.from(document.querySelectorAll('input,textarea,[contenteditable="true"]'))
    .filter(el=>visible(el)&&!sensitiveField(el)&&!el.disabled&&!el.readOnly&&
      !["hidden","password","file","checkbox","radio","submit","button","reset","image"].includes(String(el.type||"").toLowerCase()))
    .map(el=>{const label=fieldLabel(el);return label?label+" ("+(el.type||(el.isContentEditable?"editable":el.tagName.toLowerCase()))+")":null;})
    .filter(Boolean).slice(0,40);
  return (body+(fields.length?"\n\nVisible editable fields:\n"+fields.join("\n"):"")).slice(0,14000);
}
function runAgentAction(m) {
  const action=m.action, selector=typeof m.selector==="string"?m.selector:"",
    targetText=typeof m.targetText==="string"?m.targetText.trim():"",
    fieldName=typeof m.fieldLabel==="string"?m.fieldLabel.trim():"",
    text=typeof m.text==="string"?m.text:"";
  const respond=(succeeded,message)=>{try{nativePort.postMessage({type:"agent_action_result",requestId:m.requestId,action,url:location.href,succeeded,message,details:{}});}catch(_){}};
  try {
    if(action==="CLICK") {
      let el=null;
      if(selector){try{el=document.querySelector(selector);}catch(_){respond(false,"Invalid selector.");return;}
        if(el)el=el.closest('a,button,[role="button"],[role="menuitem"],input[type="button"],input[type="submit"]');
      } else if(targetText) {
        const wanted=targetText.toLowerCase();
        const found=Array.from(document.querySelectorAll('a,button,[role="button"],[role="menuitem"],input[type="button"],input[type="submit"]'))
          .filter(x=>(x.innerText||x.value||x.getAttribute("aria-label")||"").trim().toLowerCase()===wanted&&visible(x));
        if(found.length>1){respond(false,"Multiple controls match that text.");return;} el=found[0]||null;
      }
      if(!el||!visible(el)){respond(false,"The requested control is not visible or clickable.");return;}
      el.click();respond(true,"Clicked the selected page control.");return;
    }
    if(action==="TYPE_TEXT") {
      let el=null;
      if(selector){try{el=document.querySelector(selector);}catch(_){respond(false,"Invalid selector.");return;}}
      else if(fieldName){
        const wanted=fieldName.toLowerCase();
        const found=Array.from(document.querySelectorAll('input,textarea,[contenteditable="true"]'))
          .filter(x=>visible(x)&&!sensitiveField(x)&&!x.disabled&&!x.readOnly&&fieldLabel(x).trim().toLowerCase()===wanted);
        if(found.length>1){respond(false,"Multiple fields match that label.");return;} el=found[0]||null;
      }
      if(!el||!visible(el)){respond(false,"The requested input is not visible.");return;}
      const tag=el.tagName.toLowerCase(),type=String(el.type||"").toLowerCase();
      if(sensitiveField(el)||["password","hidden","file","checkbox","radio","submit","button","reset","image"].includes(type)){
        respond(false,"Nova will not type into password, verification, or payment fields.");return;
      }
      if(el.disabled||el.readOnly){respond(false,"The input is disabled or read-only.");return;}
      if(tag==="input"||tag==="textarea"){
        const proto=tag==="textarea"?HTMLTextAreaElement.prototype:HTMLInputElement.prototype;
        const setter=Object.getOwnPropertyDescriptor(proto,"value")?.set;
        if(!setter){respond(false,"This input type is unsupported.");return;} setter.call(el,text);
      } else if(el.isContentEditable) el.textContent=text;
      else {respond(false,"The selected element is not an editable text field.");return;}
      el.dispatchEvent(new Event("input",{bubbles:true}));el.dispatchEvent(new Event("change",{bubbles:true}));
      respond(true,"Entered text without submitting the form.");return;
    }
    if(action==="SCROLL"){
      const pixels=Math.max(100,Math.min(1200,Number(m.pixels)||500));
      window.scrollBy({top:m.direction==="up"?-pixels:pixels,behavior:"auto"});respond(true,"Scrolled the current page.");return;
    }
    if(action==="SUBMIT_FORM"){
      let form;try{form=document.querySelector(selector);}catch(_){respond(false,"Invalid form selector.");return;}
      if(!form||form.tagName.toLowerCase()!=="form"){respond(false,"The selected element is not a form.");return;}
      if(!form.reportValidity()){respond(false,"The form has missing or invalid fields.");return;}
      form.requestSubmit();respond(true,"Requested form submission.");return;
    }
    respond(false,"Unsupported page action.");
  } catch (_) { respond(false,"The page rejected the requested action."); }
}
function connectNative() {
  if(nativePort)return;
  try {
    const port=browser.runtime.connectNative("nova_page_reader");nativePort=port;
    port.onMessage.addListener(m=>{
      if(!m||typeof m!=="object")return;
      if(m.type==="ready"){reconnectAttempts=0;return;}
      if(typeof m.requestId!=="string"||!m.requestId)return;
      if(location.href!==m.url){sendUnavailable(m);return;}
      if(m.type==="extract") {
        try{port.postMessage({type:"page_text",requestId:m.requestId,url:location.href,title:document.title||"",text:extractPageText()});}catch(_){}
      } else if(m.type==="agent_action")runAgentAction(m);
    });
    port.onDisconnect.addListener(()=>{if(nativePort===port)nativePort=null;scheduleReconnect();});
  } catch (_) {nativePort=null;scheduleReconnect();}
}
connectNative();
