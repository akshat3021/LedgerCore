import {test} from "node:test";
import assert from "node:assert/strict";
import {amountMinor,money,operation,outcomesMatch,outcomeLabel} from "../../main/resources/static/dashboard/model.mjs";
const source="11111111-1111-1111-1111-111111111111", destination="22222222-2222-2222-2222-222222222222";
test("exact amount boundaries",()=>{
    assert.equal(amountMinor("1"),1);
    assert.equal(amountMinor("1000000000000"),1000000000000);
    for(const value of ["0","-1","1.5","1e3","1000000000001",""]) assert.throws(()=>amountMinor(value));
});
test("integer formatting",()=>{
    assert.equal(money(1),"₹0.01");
    assert.equal(money(-123456789n),"−₹12,34,567.89");
    assert.equal(money(1.2),"Unrepresentable amount");
});
test("frozen payload and key",()=>{
    const draft={source,destination,amount:"100",key:"retry-1"};
    const captured=operation("transfer",draft);
    draft.amount="200";draft.key="retry-2";
    assert.equal(captured.key,"retry-1");
    assert.equal(JSON.parse(captured.body).amountMinor,100);
    assert.ok(Object.isFrozen(captured));
    assert.throws(()=>operation("transfer",{...draft,destination:source}));
    assert.throws(()=>operation("fund",{...draft,key:"bad key"}));
});
test("response comparison rejects ambiguous outcomes",()=>{
    const a={status:201,data:{transactionId:source,amountMinor:100}}, b={status:201,data:{amountMinor:100,transactionId:source}};
    assert.ok(outcomesMatch([a,b]));
    assert.ok(!outcomesMatch([a,{...b,data:{...b.data,transactionId:destination}}]));
    assert.ok(!outcomesMatch([{status:0,data:null},{status:0,data:null}]));
    assert.equal(outcomeLabel({status:201,data:null}),"Unconfirmed");
});
