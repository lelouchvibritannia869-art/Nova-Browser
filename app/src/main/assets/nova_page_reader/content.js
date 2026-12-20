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
    .test([el.name,el.id,el.autocomplete,el.getAttribute("aria-label"),el.getAttribute("placeholder"),fieldLabel(el)].join(" "));
}
function isTextEntry(el) {
  if (!el) return false;
  const tag = el.tagName.toLowerCase();
  if (el.isContentEditable) return true;
  if (tag === "textarea") return true;
  return tag === "input" && ["text","search","email","url","tel"].includes(String(el.type || "text").toLowerCase());
}

function fieldLabel(el) {
  const labels=el.labels?Array.from(el.labels).map(x=>(x.innerText||"").trim()).filter(Boolean).join(" "):"";
  return labels || el.getAttribute("aria-label") || el.getAttribute("placeholder") || el.name || el.id || "";
}
function extractPageText(includeFieldHints = false) {
  const fields = includeFieldHints ? Array.from(document.querySelectorAll('input,textarea,[contenteditable]'))
    .filter(el => visible(el) && isTextEntry(el) && !sensitiveField(el) && !el.disabled && !el.readOnly)
    .map(el => { const label=fieldLabel(el); return label ? label + " (" + (el.type || (el.isContentEditable ? "editable" : el.tagName.toLowerCase())) + ")" : null; })
    .filter(Boolean).slice(0,40) : [];
  const visibleText = [];
  const walk = (node, editable = false) => {
    if (node.nodeType === Node.TEXT_NODE) {
      if (!editable && node.nodeValue) visibleText.push(node.nodeValue);
      return;
    }
    if (node.nodeType !== Node.ELEMENT_NODE) return;
    const el = node, tag = el.tagName.toLowerCase();
    if (["script","style","noscript","template","input","textarea","select","option"].includes(tag)) return;
    if (el.hidden || el.getAttribute("aria-hidden") === "true") return;
    const style = getComputedStyle(el);
    if (style.display === "none" || style.visibility === "hidden" || style.visibility === "collapse" || Number(style.opacity) === 0) return;
    const isEditable = editable || el.isContentEditable || (el.hasAttribute("contenteditable") && el.getAttribute("contenteditable") !== "false");
    for (const child of el.childNodes) walk(child, isEditable);
    if (["p","div","li","br","section","article","h1","h2","h3","h4","tr"].includes(tag)) visibleText.push("\n");
  };
  if (document.body) walk(document.body);
  const body = visibleText.join("").replace(/[\t\r ]+/g," ").replace(/\n{3,}/g,"\n\n").trim();
  const fieldText = fields.length ? "\n\nVisible editable fields:\n" + fields.join("\n") : "";
  const links = includeFieldHints ? Array.from(document.querySelectorAll('a[href]'))
    .filter(el => visible(el) && (el.innerText || el.getAttribute("aria-label") || "").trim())
    .map(el => {
      try {
        const url = new URL(el.href, location.href);
        if (!['http:', 'https:'].includes(url.protocol) || url.username || url.password) return null;
        const sensitive = /^(token|access_token|refresh_token|auth|authorization|api_key|apikey|key|secret|password|signature|sig|session|code|awsaccesskeyid|googleaccessid|policy|key-pair-id)$/i;
        const keys = Array.from(url.searchParams.keys());
        if (keys.some(key => sensitive.test(key) || /^(x-amz-|x-goog-)/i.test(key))) return null;
        return (el.innerText || el.getAttribute("aria-label") || "Link").trim().slice(0,100) + " — " + url.href.slice(0,500);
      } catch (_) { return null; }
    }).filter(Boolean).slice(0,20) : [];
  const linkText = links.length ? "\n\nVisible HTTP(S) links:\n" + links.join("\n") : "";
  return (body.slice(0,6500) + fieldText.slice(0,2500) + linkText.slice(0,3000)).slice(0,12000);
}

function runAgentAction(m) {
  const action=m.action, selector=typeof m.selector==="string"?m.selector.trim():"",
    targetText=typeof m.targetText==="string"?m.targetText.trim():"",
    fieldName=typeof m.fieldLabel==="string"?m.fieldLabel.trim():"",
    text=typeof m.text==="string"?m.text:"";
  const respond=(succeeded,message)=>{try{nativePort.postMessage({type:"agent_action_result",requestId:m.requestId,action,url:location.href,requestUrl:m.url,succeeded,message,details:{}});}catch(_){}};
  const clickable='a,button,[role="button"],[role="menuitem"],input[type="button"]';
  const nativeSubmit=el=>{
    const tag=el.tagName.toLowerCase(), type=String(el.type||"").toLowerCase();
    return Boolean(el.form) && (
      (tag==="button" && String(el.type||"submit").toLowerCase()==="submit") ||
      (tag==="input" && ["submit","image"].includes(type))
    );
  };
  const unique=items=>Array.from(new Set(items));
  try {
    if(action==="CLICK") {
      let el=null;
      if(selector) {
        let matches; try{matches=Array.from(document.querySelectorAll(selector));}catch(_){respond(false,"Invalid selector.");return;}
        const controls=unique(matches.map(node=>node.closest(clickable)).filter(node=>node&&visible(node)));
        if(controls.length>1){respond(false,"The selector matches multiple clickable controls.");return;}
        el=controls[0]||null;
      } else if(targetText) {
        const wanted=targetText.toLowerCase();
        const found=Array.from(document.querySelectorAll(clickable))
          .filter(x=>!nativeSubmit(x)&&(x.innerText||x.value||x.getAttribute("aria-label")||"").trim().toLowerCase()===wanted&&visible(x));
        if(found.length>1){respond(false,"Multiple controls match that text.");return;}
        el=found[0]||null;
      }
      if(!el||!visible(el)){respond(false,"The requested control is not visible or clickable.");return;}
      if(nativeSubmit(el)){respond(false,"Form submission requires the separately approved SUBMIT_FORM action.");return;}
      el.click();respond(true,"Clicked the selected page control.");return;
    }
    if(action==="TYPE_TEXT") {
      let el=null;
      if(selector) {
        let matches;try{matches=Array.from(document.querySelectorAll(selector));}catch(_){respond(false,"Invalid selector.");return;}
        if(matches.length>1){respond(false,"The selector matches multiple fields.");return;}
        el=matches[0]||null;
      } else if(fieldName) {
        const wanted=fieldName.toLowerCase();
        const found=Array.from(document.querySelectorAll('input,textarea,[contenteditable]'))
          .filter(x=>visible(x)&&isTextEntry(x)&&!sensitiveField(x)&&!x.disabled&&!x.readOnly&&fieldLabel(x).trim().toLowerCase()===wanted);
        if(found.length>1){respond(false,"Multiple fields match that label.");return;}
        el=found[0]||null;
      }
      if(!el||!visible(el)){respond(false,"The requested input is not visible.");return;}
      if(!isTextEntry(el)){respond(false,"Only text inputs, textareas, and editable regions are supported.");return;}
      if(sensitiveField(el)){respond(false,"Nova will not type into password, verification, or payment fields.");return;}
      if(el.disabled||el.readOnly){respond(false,"The input is disabled or read-only.");return;}
      if(el.tagName.toLowerCase()==="input"||el.tagName.toLowerCase()==="textarea") {
        const proto=el.tagName.toLowerCase()==="textarea"?HTMLTextAreaElement.prototype:HTMLInputElement.prototype;
        const setter=Object.getOwnPropertyDescriptor(proto,"value")?.set;
        if(!setter){respond(false,"This input type is unsupported.");return;}
        setter.call(el,text);
        if(String(el.value)!==text){respond(false,"The selected field rejected the requested text.");return;}
      } else if(el.isContentEditable) {
        el.textContent=text;
        if(el.textContent!==text){respond(false,"The editable region rejected the requested text.");return;}
      } else {respond(false,"The selected element is not an editable text field.");return;}
      el.dispatchEvent(new Event("input",{bubbles:true}));el.dispatchEvent(new Event("change",{bubbles:true}));
      respond(true,"Entered text without submitting the form.");return;
    }
    if(action==="SCROLL") {
      const pixels=Math.max(100,Math.min(1200,Number(m.pixels)||500));
      if(m.direction==="top") window.scrollTo({top:0,behavior:"auto"});
      else if(m.direction==="bottom") window.scrollTo({top:Math.max(document.documentElement.scrollHeight,document.body?.scrollHeight||0),behavior:"auto"});
      else window.scrollBy({top:m.direction==="up"?-pixels:pixels,behavior:"auto"});
      respond(true,m.direction==="top"?"Moved to the top of the page.":m.direction==="bottom"?"Moved to the bottom of the page.":"Scrolled the current page.");return;
    }
    if(action==="SCROLL_TO_ELEMENT") {
      let matches=[];
      if(selector){try{matches=Array.from(document.querySelectorAll(selector));}catch(_){respond(false,"Invalid selector.");return;}}
      else {const wanted=targetText.toLowerCase();matches=Array.from(document.querySelectorAll('a,button,[role="button"],h1,h2,h3,h4,label,[aria-label]')).filter(el=>(el.innerText||el.getAttribute("aria-label")||"").trim().toLowerCase()===wanted);}
      const found=Array.from(new Set(matches.filter(visible)));
      if(found.length!==1){respond(false,found.length?"The target matches multiple visible elements.":"The target is not visible.");return;}
      found[0].scrollIntoView({block:"center",inline:"nearest",behavior:"auto"});respond(true,"Moved the viewport to the selected page element.");return;
    }
    if(action==="SUBMIT_FORM") {
      let forms;try{forms=Array.from(document.querySelectorAll(selector));}catch(_){respond(false,"Invalid form selector.");return;}
      if(forms.length!==1||forms[0].tagName.toLowerCase()!=="form"){respond(false,"The selector must identify exactly one form.");return;}
      if(!forms[0].reportValidity()){respond(false,"The form has missing or invalid fields.");return;}
      forms[0].requestSubmit();respond(true,"Requested form submission.");return;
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
      } else if(m.type==="extract_agent_context") {
        try{port.postMessage({type:"agent_page_context",requestId:m.requestId,url:location.href,title:document.title||"",text:extractPageText(true)});}catch(_){}
      } else if(m.type==="agent_action")runAgentAction(m);
    });
    port.onDisconnect.addListener(()=>{if(nativePort===port)nativePort=null;scheduleReconnect();});
  } catch (_) {nativePort=null;scheduleReconnect();}
}
connectNative();
