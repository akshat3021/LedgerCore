import {money, operation, outcomesMatch, outcomeLabel, tokenPattern, uuidPattern} from "./model.mjs";

const root = document.getElementById("app");
const routes = {
    USER: [["accounts","Accounts","01"],["transfer","Transfer & replay","02"],["journal","Journal inspector","03"]],
    ADMIN: [["outbox","Event monitor","01"],["fund","Simulated funding","02"],["reverse","Reversals","03"],["reconcile","Reconciliation","04"]]
};
const titles = {
    accounts:["Accounts","Inspect your own simulated INR balances and posted activity."],
    transfer:["Transfer & replay","Send from an owned account and inspect the durable outcome of the same request."],
    journal:["Journal inspector","Inspect the exact debit and credit entries of a transaction you participated in."],
    outbox:["Event monitor","Durable queue state and measured worker activity from the local PostgreSQL consumer."],
    fund:["Simulated funding","Credit an existing user account using the administrator-only funding API."],
    reverse:["Compensating reversals","Reverse a posted transfer in full without modifying its original journal."],
    reconcile:["Reconciliation","Run the independent, read-only accounting checks against a committed database snapshot."]
};

let generation = 0;
let token = null, identity = null, view = "accounts", busy = false, message = null;
let accounts = null, selected = null, history = null, journal = null, report = null, monitor = null, events = null;
let drafts = {}, operations = {}, journalId = "";
const controllers = new Set();

function h(tag, attrs = {}, ...children) {
    const element = document.createElement(tag);
    for (const [key, value] of Object.entries(attrs)) {
        if (value === null || value === undefined || value === false) continue;
        if (key === "class") element.className = value;
        else if (key === "value") element.value = value;
        else if (key === "onclick" || key === "onsubmit" || key === "oninput") element.addEventListener(key.slice(2), value);
        else if (value === true) element.setAttribute(key, "");
        else element.setAttribute(key, String(value));
    }
    for (const child of children.flat(Infinity)) {
        if (child === null || child === undefined || child === false) continue;
        element.append(child instanceof Node ? child : document.createTextNode(String(child)));
    }
    return element;
}
const div = (cls,...children) => h("div",{class:cls},...children);
const p = (text,cls="muted") => h("p",{class:cls},text);
const btn = (text,fn,cls="secondary",disabled=false) => h("button",{type:"button",class:cls,onclick:fn,disabled:busy||disabled},text);
const card = (...children) => div("card",...children);
const title = (text,sub=null) => div("stack",h("h2",{},text),sub?p(sub,"muted small"):null);
const actions = (...children) => div("actions",...children);
const empty = text => div("empty",text);
const badge = (text,tone="") => h("span",{class:"badge "+tone},text);
const status = value => badge(value,["ACTIVE","DELIVERED","COMMITTED"].includes(value)?"good":value==="DEAD"?"bad":"warn");
const mono = text => h("span",{class:"mono"},text);
const date = value => value ? new Date(value).toLocaleString("en-IN",{dateStyle:"medium",timeStyle:"short"}) : "—";
const shortId = id => id ? id.slice(0,8)+"…"+id.slice(-4) : "—";
const metric = (label,value,help,tone="") => div("card metric "+tone,div("metric-label",label),div("metric-value",value),div("metric-help",help));
const detail = (label,value) => div("detail-row",h("span",{},label),h("span",{},value));
const banner = () => message ? h("div",{class:"notice "+message.tone,role:message.tone==="error"?"alert":"status"},message.text) : null;
const brand = () => div("brand",h("span",{class:"mark","aria-hidden":"true"},"LC"),"LedgerCore");

function table(headers, rows, caption="") {
    return div("card flush",
        div("table-wrap",h("table",{},h("thead",{},h("tr",{},headers.map(v=>h("th",{scope:"col"},v)))),
            h("tbody",{},rows))),
        caption ? div("card-caption",caption):null);
}
const row = (...cells) => h("tr",{},cells.map(item=>h("td",{},item)));
function input(label,name,value,placeholder="",hint="",type="text",oninput=null) {
    return h("label",{},label,h("input",{name,type,value,placeholder,required:true,autocomplete:"off",spellcheck:"false",
        disabled:busy,oninput}),hint?h("span",{class:"hint"},hint):null);
}
function reset(reason=null) {
    generation++;
    for(const c of controllers) c.abort();
    controllers.clear();
    token=null;identity=null;busy=false;view="accounts";
    accounts=selected=history=journal=report=monitor=events=null;
    drafts={};operations={};journalId="";
    message=reason?{text:reason,tone:"warn"}:null;
    render();
}
window.addEventListener("pagehide",()=>reset());
async function raw(path,credential,options={}) {
    const controller=new AbortController(); controllers.add(controller);
    const timer=setTimeout(()=>controller.abort(),12000);
    try {
        const headers={Accept:"application/json",Authorization:"Bearer "+credential};
        if(options.body!==undefined) headers["Content-Type"]="application/json";
        if(options.key) headers["Idempotency-Key"]=options.key;
        const response=await fetch("/api/v1"+path,{method:options.method||"GET",body:options.body,headers,
            credentials:"omit",cache:"no-store",redirect:"error",referrerPolicy:"no-referrer",signal:controller.signal});
        let data=null;
        try {data=await response.json();} catch { /* non-JSON response is unconfirmed for writes */ }
        return {status:response.status,data};
    } catch {
        return {status:0,data:null};
    } finally { clearTimeout(timer); controllers.delete(controller); }
}
function errorText(result) {
    if(result.status===0) return "Request did not return a response. Check the local server and connection.";
    const code=typeof result.data?.code==="string"?result.data.code:"REQUEST_FAILED";
    return `HTTP ${result.status} · ${code}`;
}
function active(g) {if(g!==generation) throw new Error("Connection changed.");}
async function get(path,g,options={}) {
    const result=await raw(path,token,options);active(g);
    if(result.status===401){reset("Credential no longer accepted. Reconnect with a valid token.");throw new Error("Disconnected");}
    if(result.status<200||result.status>=300||result.data===null) throw new Error(errorText(result));
    return result.data;
}
async function run(task) {
    if(busy) return;
    const g=generation;busy=true;message=null;render();
    try {await task(g);}
    catch(e){if(g===generation) message={tone:"error",text:e.message||"Request failed."};}
    finally{if(g===generation){busy=false;render();}}
}
async function connect(value) {
    if(!tokenPattern.test(value)){message={tone:"error",text:"Enter a 64-character lowercase hexadecimal bearer token."};render();return;}
    await run(async g=>{
        const result=await raw("/session",value);active(g);
        if(result.status!==200||!routes[result.data?.role]||!uuidPattern.test(result.data?.id||""))
            throw new Error(errorText(result));
        token=value;identity=result.data;view=routes[identity.role][0][0];
        await refresh(g);
    });
}
function loginScreen() {
    const form=h("form",{class:"form",onsubmit:e=>{e.preventDefault();connect(e.currentTarget.elements.credential.value.trim());}},
        input("Bearer token","credential","","64 lowercase hexadecimal characters","Use an operator-provisioned USER or ADMIN token. It stays in this tab’s memory only.","password"),
        h("button",{class:"primary",type:"submit",disabled:busy},busy?"Connecting…":"Connect to LedgerCore"));
    return div("login",
        h("section",{class:"login-story"},brand(),
            div("hero",h("h1",{},"Inspect every entry."),
                p("A local operations console for an atomic, double-entry transaction engine.",""),
                div("ledger-visual",div("technical","DOUBLE-ENTRY JOURNAL"),
                    div("demo-row",h("span",{},"Debit"),h("span",{class:"technical"},"→ source")),
                    div("demo-row",h("span",{},"Credit"),h("span",{class:"technical"},"→ destination")),
                    div("demo-row",h("span",{},"Commit"),badge("Atomic","good")))),
            div("story-foot","Simulated ledger · INR minor units · PostgreSQL")),
        h("main",{class:"login-main"},div("login-panel",
            div("stack",h("h2",{},"Connect to your workspace"),p("The server verifies your identity and determines which operations you can access.")),
            banner(),form,div("note","Local simulator. No real money or public registration. Provision credentials using docs/AUTHENTICATION.md."))));
}
async function loadAccounts(g,after=null) {
    const page=await get("/accounts?limit=25"+(after?"&after="+encodeURIComponent(after):""),g);
    accounts=page; selected=null;history=null;
    if(page.items.length) await selectAccount(page.items[0].accountId,g);
}
async function selectAccount(id,g,after=null) {
    if(!uuidPattern.test(id))throw new Error("Invalid account.");
    const [a,t]=await Promise.all([get("/accounts/"+id,g),get("/accounts/"+id+"/transactions?limit=25"+(after?"&after="+encodeURIComponent(after):""),g)]);
    active(g);selected=a;history=t;
}
async function refresh(g) {
    if(view==="accounts") await loadAccounts(g);
    else if(view==="outbox"){
        const [snapshot,list]=await Promise.all([get("/admin/outbox",g),get("/admin/outbox/events?limit=50",g)]);
        active(g);monitor=snapshot;events=list;
    }
}
function navigate(next) { if(busy)return;view=next;message=null;render();if(next==="accounts"||next==="outbox")run(refresh); }
function inspect(id){journalId=id;view="journal";journal=null;render();run(inspectJournal);}
function copyText(value) {
    navigator.clipboard.writeText(value).then(()=>{message={tone:"",text:"Copied identifier."};render();},
        ()=>{message={tone:"warn",text:"Clipboard unavailable. Select the identifier and copy it manually."};render();});
}
function accountsView() {
    const rows=(accounts?.items||[]).map(a=>h("tr",{class:selected?.accountId===a.accountId?"selected":""},
        h("td",{class:"id-cell"},div("account-cell",h("span",{class:"mono",title:a.accountId},a.accountId),status(a.status))),
        h("td",{class:"amount"},money(a.balanceMinor)),h("td",{},btn("Inspect",()=>run(g=>selectAccount(a.accountId,g)),"subtle"))));
    const accountTable=rows.length?table(["Account ID","Balance",""],rows,"Showing up to 25 owned accounts in UUID order."):card(empty(accounts?"No accounts yet. Create your first simulated account.":"Load accounts to begin."));
    const historyRows=(history?.items||[]).map(t=>row(status(t.kind),mono(shortId(t.transactionId)),money(t.amountMinor),date(t.postedAt),btn("Journal",()=>inspect(t.transactionId),"subtle")));
    return [
        div("grid cols-3",metric("Accounts on this page",accounts?.items.length??"—","Owned accounts only"),metric("Selected account balance",selected?money(selected.balanceMinor):"—","Current simulated INR", "good"),metric("Transactions on this page",history?.items.length??"—","Posted entries for selected account")),
        div("grid cols-2",div("stack",
            div("card-head",h("h2",{},"Owned accounts"),btn("Create account",()=>run(async g=>{
                let a;
                try { a=await get("/accounts",g,{method:"POST",body:"{}"}); }
                catch(e) { active(g); throw new Error(e.message+" Account creation is not idempotent; refresh before retrying."); }
                await loadAccounts(g);await selectAccount(a.accountId,g);
                message={tone:"",text:"Created simulated account "+a.accountId};
            }),"primary")),
            accountTable,actions(btn("First page",()=>run(g=>loadAccounts(g)), "secondary",!accounts),btn("Next page",()=>run(g=>loadAccounts(g,accounts.nextAfter)),"secondary",!accounts?.nextAfter))),
            card(title("Account detail"),selected?[
                div("metric-value",money(selected.balanceMinor)),div("detail-list",
                    detail("Account",mono(selected.accountId)),detail("Currency",selected.currency),detail("Status",status(selected.status)),detail("Created",date(selected.createdAt))),
                actions(btn("Copy account ID",()=>copyText(selected.accountId)),btn("Transfer from account",()=>{drafts.transfer={...draftFor("transfer"),source:selected.accountId};navigate("transfer");},"primary",!!operations.transfer))]
                :empty("Select an owned account."))),
        div("stack",div("card-head",h("h2",{},"Posted transaction history"),selected?mono(shortId(selected.accountId)):null),
            historyRows.length?table(["Kind","Transaction","Amount","Posted",""],historyRows,"UUID-ordered history. Each page is a separate read."):card(empty(selected?"No posted transactions on this page.":"Select an account to inspect history.")),
            actions(btn("First page",()=>run(g=>selectAccount(selected.accountId,g)),"secondary",!selected),
                btn("Next page",()=>run(g=>selectAccount(selected.accountId,g,history.nextAfter)),"secondary",!history?.nextAfter)))
    ];
}
function draftFor(kind) {
    if(!drafts[kind]) drafts[kind]={key:crypto.randomUUID(),source:"",destination:"",amount:"",original:""};
    return drafts[kind];
}
function opInput(kind,label,name,placeholder,hint="") {
    const draft=draftFor(kind);
    return input(label,name,draft[name],placeholder,hint,"text",e=>draft[name]=e.target.value.trim());
}
async function dispatch(kind,count,g) {
    const current=operations[kind], credential=token;
    const results=await Promise.all(Array.from({length:count},()=>raw(current.request.path,credential,{method:"POST",key:current.request.key,body:current.request.body})));
    active(g);
    if(results.some(r=>r.status===401)){
        reset("Credential rejected. A dispatched request may have committed. Reuse its original key and payload after reconnecting.");
        return;
    }
    current.results=[...current.results,...results].slice(-12);current.lastBatch=results;
    message={tone:results.some(r=>outcomeLabel(r)==="Unconfirmed")?"warn":"",text:results.some(r=>outcomeLabel(r)==="Unconfirmed")
        ?"Outcome is unconfirmed. Replay the identical key and payload; do not create a replacement transaction."
        :count>1?(outcomesMatch(results)?"Concurrent responses match for the same request.":"Concurrent responses differ or were unconfirmed or not comparable. Inspect all responses.")
            :`Request returned ${results[0].status} · ${outcomeLabel(results[0])}`};
}
function operationView(kind) {
    const d=draftFor(kind), current=operations[kind], isReverse=kind==="reverse";
    const operationName={transfer:"Post transfer",fund:"Fund account",reverse:"Reverse transfer"}[kind];
    let form;
    if(!current) {
        form=h("form",{class:"form",onsubmit:e=>{
            e.preventDefault();
            run(async g=>{
                const request=operation(kind,d);operations[kind]={request,results:[],lastBatch:[]};render();
                await dispatch(kind,1,g);
            });
        }},
        kind==="transfer"?opInput(kind,"Source account UUID","source","Owned account UUID"):null,
        !isReverse?opInput(kind,"Destination account UUID","destination","Recipient account UUID"):opInput(kind,"Original transfer UUID","original","Transaction UUID","Must be an eligible posted TRANSFER."),
        !isReverse?opInput(kind,"Amount (paise)","amount","2500","For example, 2500 paise = ₹25.00. Integer only."):null,
        opInput(kind,"Idempotency key","key","Unique key","Keep this key for the exact same operation. Save it privately if you need to reconnect."),
        h("button",{type:"submit",class:"primary",disabled:busy},operationName));
    } else {
        form=div("stack",div("note","The request is locked. Replays send this exact key and serialized payload."),
            div("detail-row",h("span",{},"Key"),mono(current.request.key)),
            div("result-block",h("pre",{},JSON.stringify(JSON.parse(current.request.body),null,2))),
            actions(btn("Replay request",()=>run(g=>dispatch(kind,1,g)),"primary"),btn("Replay ×4 concurrently",()=>run(g=>dispatch(kind,4,g))),
                btn("Copy key",()=>copyText(current.request.key))),
            btn("New operation",()=>{
                if(!window.confirm("Start a separate operation with a new key? If an earlier response was unconfirmed, replay it first."))return;
                delete operations[kind];delete drafts[kind];message=null;render();
            },"danger"));
    }
    const last=current?.results?.at(-1), matches=current?.lastBatch?.length>1?outcomesMatch(current.lastBatch):null;
    const receipt=last?.status===201&&last.data?.transactionId?last.data:null;
    return div("grid cols-op",
        card(title(operationName,isReverse?"No partial reversal or in-place edits.":"All amounts are simulated; the server validates and commits the ledger."),
            form,div("note","Concurrent replay uses four copies of one frozen request. A new key is a different business operation.")),
        card(div("card-head",h("h2",{},"Request evidence"),last?badge(outcomeLabel(last),last.status===201?"good":last.status===0||last.status>=500?"warn":"bad"):null),
            !last?empty("Submit an operation to view the actual API response."):null,
            matches===null?null:div("notice "+(matches?"":"warn"),matches?"Latest concurrent batch: matching API responses.":"Latest concurrent batch: responses differ or were unconfirmed."),
            receipt?div("detail-list",detail("Transaction",mono(receipt.transactionId)),detail("Journal",mono(receipt.journalId)),detail("Amount",money(receipt.amountMinor)),detail("Posted",date(receipt.postedAt)),
                actions(btn("Copy transaction ID",()=>copyText(receipt.transactionId)),identity.role==="USER"?btn("Inspect journal",()=>inspect(receipt.transactionId),"primary"):null)):null,
            current?.results?.length?div("receipt-list",current.results.slice().reverse().map(r=>div("result-block",div("card-head",h("strong",{},"HTTP "+(r.status||"—")),badge(outcomeLabel(r),r.status===201?"good":"warn")),h("pre",{},r.data===null?"No JSON response received.":JSON.stringify(r.data,null,2))))):null));
}
async function inspectJournal(g) {
    if(!uuidPattern.test(journalId))throw new Error("Enter a valid transaction UUID.");
    const id=journalId.toLowerCase();
    journal=null;
    const [transaction,entries]=await Promise.all([get("/transactions/"+id,g),get("/transactions/"+id+"/journal",g)]);
    active(g);journal={transaction,entries};
}
function journalView() {
    const form=h("form",{class:"form",onsubmit:e=>{e.preventDefault();journalId=e.currentTarget.elements.transaction.value.trim();run(inspectJournal);}},
        input("Transaction UUID","transaction",journalId,"Posted transaction UUID","","text",e=>journalId=e.target.value.trim()),
        h("button",{type:"submit",class:"primary",disabled:busy},"Inspect transaction"));
    if(!journal)return [card(title("Find transaction"),form),card(empty("Access is limited to transactions involving your own accounts."))];
    const {transaction:t,entries:j}=journal;
    const total=direction=>j.postings.filter(x=>x.direction===direction).reduce((sum,x)=>sum+BigInt(x.amountMinor),0n);
    const debit=total("DEBIT"),credit=total("CREDIT"),balanced=j.postings.length===2&&debit===credit;
    return [card(title("Find transaction"),form),div("grid cols-3",metric("Debits",money(debit),"Exact posted minor units"),metric("Credits",money(credit),"Exact posted minor units"),metric("Journal arithmetic",balanced?"Balanced":"Check entries","This check is not independent reconciliation",balanced?"good":"warn")),
        card(title("Posted transaction"),div("detail-list",detail("Transaction",mono(t.transactionId)),detail("Kind",status(t.kind)),detail("Journal",mono(j.journalId)),detail("Source",mono(t.sourceAccountId)),detail("Destination",mono(t.destinationAccountId)),detail("Posted",date(t.postedAt)),detail("Reversal of",mono(t.reversalOf||"—")))),
        table(["Account ID","Direction","Amount"],j.postings.map(x=>row(mono(x.accountId),badge(x.direction,x.direction==="CREDIT"?"good":""),money(x.amountMinor))),"Both postings are the actual sealed journal returned by the API.")];
}
function reconcileView() {
    return [card(div("card-head",title("Independent accounting audit","Read-only snapshot; does not repair ledger records."),btn("Run reconciliation",()=>run(async g=>{report=null;report=await get("/admin/reconciliation",g);}),"primary")),
        !report?empty("Run reconciliation to retrieve current evidence."):div("notice "+(report.discrepancies.length?"error":""),report.discrepancies.length?`${report.discrepancies.length} discrepancies reported.`:"No discrepancies in the checks performed.")),
        report?div("grid cols-3",metric("Accounts checked",report.accountsChecked,"Independent snapshot"),metric("Transactions checked",report.transactionsChecked,"Independent snapshot"),metric("Discrepancies",report.discrepancies.length,date(report.snapshotAt),report.discrepancies.length?"warn":"good")):null,
        report?.discrepancies.length?table(["Check","Subject","Expected","Actual"],report.discrepancies.map(d=>row(d.code,mono(d.subject),mono(d.expected),mono(d.actual)))):null];
}
function outboxView() {
    if(!monitor)return card(empty("Refresh to load event processing metrics."));
    const q=monitor.queue,w=monitor.worker,total=q.pending+q.inFlight+q.delivered+q.dead;
    const count=(label,val)=>detail(label,String(val));
    return [
        div("grid cols-4",metric("Pending",q.pending,"Durable, awaiting claim"),metric("In flight",q.inFlight,"Currently leased"),metric("Delivered",q.delivered,"Acknowledged", "good"),metric("Dead",q.dead,"Exhausted without receipt","warn")),
        div("grid cols-2",
            card(div("card-head",h("h2",{},"Queue progress"),badge(w.enabled?"Worker enabled":"Worker disabled",w.enabled?"good":"warn")),
                h("progress",{class:"progress",max:Math.max(total,1),value:q.delivered,"aria-label":"Delivered events"}),
                p(`${q.delivered} of ${total} events acknowledged · Observed ${date(monitor.observedAt)}`,"small muted"),
                div("detail-list",count("Receipts recorded",q.receipts),count("Retry pending",q.retryPending),count("Expired leases",q.expiredLeases),count("Oldest unfinished (seconds)",q.oldestUnfinishedSeconds))),
            card(title("Worker telemetry","Counters are process-local and reset when the JVM restarts."),
                div("detail-list",count("Polls",w.polls),count("Total poll time (ms)",Number(w.totalPollMillis).toFixed(2)),count("Infrastructure failures",w.infrastructureFailures),count("Delivery failures",w.deliveryFailures),count("Stale claims",w.staleClaims)))),
        div("stack",div("card-head",h("h2",{},"Recent event records"),p("Up to 50 most recently queued","small muted")),
            events?.length?table(["Event / transaction ID","Kind","State","Attempts","Occurred","Last error"],events.map(e=>row(mono(e.eventId),e.kind,status(e.state),e.attempts,date(e.occurredAt),e.lastError||"—")),"Local durable receipt consumer · no external broker or redrive control."):card(empty("No event records.")))];
}
function screen() {
    const [heading,description]=titles[view];
    let body;
    switch(view){case "accounts":body=accountsView();break;case "journal":body=journalView();break;case "outbox":body=outboxView();break;case "reconcile":body=reconcileView();break;default:body=operationView(view);}
    const canRefresh=view==="accounts"||view==="outbox";
    return div("shell",h("aside",{class:"sidebar"},
        brand(),div("scope",div("role",identity.role==="ADMIN"?"Administrator":"Account holder"),mono(identity.id)),
        div("stack",div("nav-label","Workspace"),h("nav",{class:"nav","aria-label":"Workspace"},routes[identity.role].map(([id,label,code])=>h("button",{type:"button","aria-current":view===id?"page":null,disabled:busy,onclick:()=>navigate(id)},h("span",{class:"nav-code","aria-hidden":"true"},code),label)))),
        div("sidebar-foot",div("", "Simulated ledger",h("div",{},"Session in tab memory")),h("button",{type:"button",class:"secondary",onclick:()=>reset()},"Disconnect"))),
        div("workspace",h("header",{class:"topbar"},div("breadcrumb","Workspace / ",h("strong",{},heading)),div("local-status",h("span",{class:"dot","aria-hidden":"true"}),identity.role+" · "+shortId(identity.id))),
            h("main",{class:"content","aria-busy":busy},div("page-title",div("",h("h1",{},heading),p(description)),canRefresh?btn(busy?"Loading…":"Refresh",()=>run(refresh)):null),banner(),busy?p("Working with the local API…","small muted"):null,body)));
}
function render(){root.replaceChildren(identity?screen():loginScreen());}
render();
