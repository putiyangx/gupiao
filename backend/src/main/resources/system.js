"use strict";

// CSV is an import convenience; the server independently validates every field and calculation.
function systemCsv(text, columns, limit = 500) {
    if (text.length > 200000) throw new Error("输入过长，请缩小数据范围。");
    if (!text.trim()) return [];
    const rows = []; let row = [], value = "", quoted = false, closedQuote = false;
    for (let i = 0; i <= text.length; i++) {
        const char = i === text.length ? "\n" : text[i];
        if (quoted) {
            if (char === '"' && text[i + 1] === '"') { value += '"'; i++; }
            else if (char === '"') { quoted = false; closedQuote = true; }
            else if (i === text.length) throw new Error("CSV 引号没有闭合。");
            else value += char;
            continue;
        }
        if (char === '"' && value === "" && !closedQuote) { quoted = true; continue; }
        if (char === ',' || char === '\n' || char === '\r') {
            row.push(value.trim()); value = ""; closedQuote = false;
            if (char !== ',') {
                if (row.some(x => x !== "")) {
                    if (row.length !== columns) throw new Error(`第 ${rows.length + 1} 行需要 ${columns} 列，当前有 ${row.length} 列。`);
                    rows.push(row);
                    if (rows.length > limit) throw new Error(`最多录入 ${limit} 行。`);
                }
                row = [];
                if (char === '\r' && text[i + 1] === '\n') i++;
            }
        } else {
            if (closedQuote && char.trim()) throw new Error("CSV 引号之后需要逗号或换行。");
            if (char === '"') throw new Error("包含引号的单元格需要用双引号包裹。");
            value += char;
        }
    }
    return rows;
}
function systemInteger(value, label) {
    if (!/^[1-9]\d*$/.test(value) || !Number.isSafeInteger(Number(value))) throw new Error(label + "须为正整数。");
    return Number(value);
}
function systemDecimal(value, label) {
    if (!/^\d+(\.\d+)?$/.test(value) || value.length > 32) throw new Error(label + "须为明确的非负十进制数，未知不要填0。");
    return value;
}
function systemBoolean(value) {
    if (value !== "0" && value !== "1") throw new Error("交易状态须明确填写1或0，不能留空。");
    return value === "1";
}
function parseSystemField(field) {
    const value = field.value.trim();
    switch (field.dataset.codec) {
        case "tokens": return [...new Set(value.split(/[,，]/).map(x => x.trim()).filter(Boolean))];
        case "ids": {
            if (!value) throw new Error("请填写需要归组的成交编号。");
            const ids=value.split(/[,，]/).map(x=>systemInteger(x.trim(),"成交编号"));
            if (new Set(ids).size !== ids.length) throw new Error("成交编号不能重复。");
            return ids;
        }
        case "positions": case "position": {
            const rows=systemCsv(value,9,200).map(row => ({
                symbol:row[0], name:row[1], sector:row[2], themes:[...new Set(row[3].split('/').map(x=>x.trim()).filter(Boolean))],
                shares:systemInteger(row[4],"持股数"),price:systemDecimal(row[5],"现价"),
                stopPrice:row[6] ? systemDecimal(row[6],"止损参考价") : null,
                feesBuffer:systemDecimal(row[7],"费用缓冲"),planId:row[8] ? systemInteger(row[8],"计划编号") : null,
            }));
            if (field.dataset.codec === "positions") return rows;
            if (rows.length > 1) throw new Error("拟买入方案最多填写一行。");
            return rows[0] || null;
        }
        case "followup": return systemCsv(value,3,21).map(row=>({date:row[0],stockClose:systemDecimal(row[1],"个股收盘价"),benchmarkClose:systemDecimal(row[2],"基准收盘价")}));
        case "bars": return systemCsv(value,9).map(row=>({date:row[0],open:systemDecimal(row[1],"开盘价"),high:systemDecimal(row[2],"最高价"),
            low:systemDecimal(row[3],"最低价"),close:systemDecimal(row[4],"收盘价"),volume:systemDecimal(row[5],"成交量"),
            tradable:systemBoolean(row[6]),buyAllowed:systemBoolean(row[7]),sellAllowed:systemBoolean(row[8])}));
        default: throw new Error("未知输入类型，请刷新页面。");
    }
}

function systemExample() {
    const rows = [], dates = []; let date = new Date("2026-01-05T00:00:00Z");
    for (let i=0;i<85;i++) {
        while(date.getUTCDay()===0 || date.getUTCDay()===6) date.setUTCDate(date.getUTCDate()+1);
        const day=date.toISOString().slice(0,10); dates.push(day);
        let close=i<60 ? 8 + i*0.03 : i===60 ? 10 : i<75 ? 10.05+(i-61)*0.18 : 12.4-(i-75)*0.29;
        const open=i<=60 ? close-0.02 : i===61 ? 10.05 : i<75 ? close-0.12 : close+0.08;
        rows.push([day,open.toFixed(2),(Math.max(open,close)+0.08).toFixed(2),(Math.min(open,close)-0.08).toFixed(2),close.toFixed(2),"1000000","1","1","1"].join(','));
        date.setUTCDate(date.getUTCDate()+1);
    }
    return {instrument:"SYNTHETIC",source:"合成教学示例；不对应真实证券或真实市场交易日",signalDate:dates[60],equity:"100000",cash:"100000",riskBudget:"500",maxPositionValue:"10000",feePerOrder:"5",slippageBps:"5",bars:rows.join('\n'),rawPricesConfirmed:false,sessionsConfirmed:false};
}

document.addEventListener("click", event=> {
    const button=event.target.closest("[data-lab-example]"); if(!button) return;
    if(writeInFlight) {showFeedback("请等待上一项保存完成。");return;}
    const form=button.closest("form");
    if(form.dataset.dirty==="true" && !window.confirm("用合成教学示例替换当前尚未保存的实验输入？")) return;
    const sample=systemExample();
    for(const field of form.elements) if(Object.prototype.hasOwnProperty.call(sample,field.name)) {
        if(field.type==="checkbox") field.checked=sample[field.name]; else field.value=sample[field.name];
    }
    try {saveJournalDraft(form);showFeedback("已填入合成示例。请阅读来源与假设，明确核对两项声明后再运行。");} catch(error) {showFeedback(error.message);}
});

document.addEventListener("change",event=>{
    const field=event.target;
    if(field.name!=="withinPlan") return;
    const note=field.form?.querySelector(".plan-range-note");
    if(note) note.textContent=field.value==="YES" ? "已记录你的判断；保存理由后仍需按对应规则检查和明确建立计划。" :
        "当前不在计划范围或尚未核实。可以保存反证与原因，继续观察或记录放弃；不自动转成买入计划。";
});
