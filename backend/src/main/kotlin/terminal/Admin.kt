package terminal

import com.example.data.local.*
import com.example.domain.model.AlertType
import com.example.domain.premarket.*
import com.google.gson.JsonObject
import java.net.URLEncoder
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private fun e(value: Any?): String = value?.toString().orEmpty().replace("&","&amp;").replace("<","&lt;")
    .replace(">","&gt;").replace("\"","&quot;").replace("'","&#39;")
private fun url(text: String) = URLEncoder.encode(text, Charsets.UTF_8)
private val dates = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss").withZone(ZoneId.of("Asia/Shanghai"))
private fun time(ms: Long?) = ms?.let { dates.format(Instant.ofEpochMilli(it)) } ?: "—"
private fun doc(title:String,csrf:String,content:String) = """<!doctype html><html lang="zh-CN"><head><meta charset="utf-8">
    <meta name="viewport" content="width=device-width,initial-scale=1"><meta name="csrf-token" content="${e(csrf)}">
    <title>${e(title)} · A股智策终端</title><link rel="stylesheet" href="/admin/ui.css">
    <script defer src="/admin/ui.js"></script><script defer src="/admin/starter.js"></script><script defer src="/admin/system.js"></script></head><body>$content</body></html>"""
internal fun loginPage(csrf:String,error:String="") = doc("管理登录",csrf,"""
    <main class="login"><div class="brand"><b>智</b> A股智策终端</div><h1>管理后台登录</h1>
    <form method="post" action="/admin/login"><input type="hidden" name="csrf" value="${e(csrf)}">
    <label>账号<input name="username" autocomplete="username" value="admin" required autofocus></label>
    <label>密码<input name="password" type="password" autocomplete="current-password" required></label>
    <p role="alert" class="error">${e(error)}</p><button class="primary">登录</button></form></main>""")
private val sections = linkedMapOf("coach" to "交易教练", "system" to "交易系统", "overview" to "总览","watchlist" to "自选股","holdings" to "持仓",
    "alerts" to "提醒规则","briefing" to "盘前简报","ops" to "任务与设备")

internal suspend fun adminPage(store:Store,market:MarketService,account:Account,csrf:String,section:String,mode:String="PAPER",systemFrom:Long?=null,systemTo:Long?=null):String {
    require(mode in setOf("PAPER", "LIVE")) { "请选择模拟练习或实盘记录" }
    val tab = section.takeIf(sections::containsKey) ?: "overview"
    val title = sections.getValue(tab)
    val nav = sections.entries.joinToString("") { (key,label) ->
        """<a href="/admin?tab=$key"${if(key==tab) " aria-current=\"page\"" else ""}>$label</a>"""
    }
    val body = when(tab) {
        "coach" -> journalPage(JournalStore(store).snapshot(mode), store.watchlist())
        "system" -> tradingSystemPage(TradingSystemStore(store).snapshot(mode,systemFrom,systemTo), JournalStore(store).snapshot(mode), if(mode=="PAPER") LabStore(store).snapshot() else null)
        "watchlist" -> watchPage(store.watchlist())
        "holdings" -> holdingsPage(store.holdings())
        "alerts" -> alertsPage(store.alerts(),store.settings(),store.holdingRuleIds())
        "briefing" -> briefingPage(market.snapshot(),market.industries(),market.events())
        "ops" -> operations(market.status(),account.devices())
        else -> overview(store)
    }
    return doc(title,csrf,"""<header><a class="brand" href="/admin"><b>智</b> A股智策终端</a>
        <button class="quiet" data-action="/api/v1/auth/logout" data-done="/admin/login">退出登录</button></header>
        <div class="layout"><nav aria-label="管理菜单">$nav</nav><main><h1>$title</h1>
        <p id="feedback" role="status" hidden></p>$body</main></div>""")
}
private fun table(headers:List<String>, rows:List<List<String>>, empty:String):String {
    if(rows.isEmpty()) return """<p class="empty">${e(empty)}</p>"""
    return """<div class="scroll"><table><thead><tr>${headers.joinToString(""){"<th scope=\"col\">${e(it)}</th>"}}</tr></thead><tbody>${
        rows.joinToString("") { row -> "<tr>"+row.joinToString("") { "<td>$it</td>" }+"</tr>" }}</tbody></table></div>"""
}
private fun panel(title:String,content:String) = """<section class="panel"><h2>${e(title)}</h2>$content</section>"""
private fun apiForm(path:String,fields:String,method:String="POST",button:String="保存") =
    """<form class="fields" data-endpoint="${e(path)}" data-method="$method">$fields<button class="primary">${e(button)}</button></form>"""
private fun input(key:String,label:String,value:Any?=null,type:String="text",required:Boolean=true) =
    """<label>${e(label)}<input name="$key" type="$type" value="${e(value)}" ${if(required)"required" else ""} ${if(type=="number")"step=\"any\"" else ""}></label>"""
private fun hidden(key:String,value:Any?) = """<input type="hidden" name="$key" value="${e(value)}">"""
private fun check(key:String,label:String,yes:Boolean) =
    """<label class="check"><input type="checkbox" name="$key" ${if(yes) "checked" else ""}>${e(label)}</label>"""
private fun details(label:String,form:String) = """<details><summary>${e(label)}</summary>$form</details>"""
private fun action(path:String,label:String,method:String="POST",confirm:Boolean=false) =
    """<button type="button" class="quiet" data-action="${e(path)}" data-method="$method"${if(confirm)" data-confirm=\"确认${e(label)}？\"" else ""}>${e(label)}</button>"""
private fun stock(name:String,symbol:String) = "<strong>${e(name)}</strong><small>${e(symbol)}</small>"
private fun overview(db:Store):String {
    val state = db.state()
    val inbox = db.messages(null)
    val totals = listOf("自选股" to state.watchlist.size,"持仓记录" to state.holdings.size,
        "启用的提醒" to state.alerts.count { it.isEnabled },"未读消息" to inbox.unreadCount)
    val stats = totals.joinToString("", "<div class=\"stats\">","</div>") { (label,n) -> "<div><span>$label</span><strong>$n</strong></div>" }
    val messages = table(listOf("消息","时间（北京时间）","状态"),inbox.items.take(15).map {
        listOf("<strong>${e(it.title)}</strong><small>${e(it.body)}</small>",time(it.createdAt),if(it.readAt==null)"未读" else "已读")
    },"暂时没有消息")
    val logs = table(listOf("股票","触发价格","提醒","触发时间"),state.alertLogs.take(30).map {
        listOf(stock(it.name,it.symbol),e(it.triggerPrice),e(it.message),time(it.triggeredAt))
    },"暂时没有触发记录")
    return panel("从计划到复盘", """<p>记录事前依据、真实成交和执行情况，逐步找到适合自己的规则。</p><a href="/admin?tab=coach">打开交易教练</a>""")+stats+panel("最近消息",messages)+panel("提醒触发记录",logs)
}
private fun watchPage(rows:List<WatchlistEntity>):String {
    fun form(w:WatchlistEntity?) = apiForm("/api/v1/watchlist",
        (if(w==null) input("symbol","证券代码") else hidden("symbol",w.symbol))+
        input("name","股票名称",w?.name)+input("sector","分组",w?.sector ?: "A股自选"))
    return panel("添加自选",form(null))+panel("自选列表",table(listOf("股票","分组","操作"),rows.map {
        listOf(stock(it.name,it.symbol),e(it.sector),details("编辑",form(it))+action("/api/v1/watchlist/${url(it.symbol)}","移除自选","DELETE",true))
    },"自选列表为空"))
}
private fun holdingsPage(rows:List<HoldingEntity>):String {
    fun form(h:HoldingEntity?) = apiForm("/api/v1/holdings",hidden("id",h?.id ?: 0)+
        (if(h==null)input("symbol","证券代码") else hidden("symbol",h.symbol))+
        input("name","股票名称",h?.name)+input("shares","股数",h?.shares,"number")+input("costPrice","成本价",h?.costPrice,"number")+
        input("targetTakeProfit","止盈价",h?.targetTakeProfit,"number",false)+input("targetStopLoss","止损价",h?.targetStopLoss,"number",false)+
        input("notes","备注",h?.notes,required=false)+check("createAutoAlerts","同步止盈止损提醒",h==null))
    return panel("新建持仓",form(null))+panel("持仓列表",table(listOf("股票","股数","成本价","止盈 / 止损","操作"),rows.map {
        listOf(stock(it.name,it.symbol),e(it.shares),e(it.costPrice),"${e(it.targetTakeProfit ?: "—")} / ${e(it.targetStopLoss ?: "—")}",
            details("编辑",form(it))+action("/api/v1/holdings/${it.id}","删除持仓","DELETE",true))
    },"暂时没有持仓"))
}
private fun option(value:String,label:String,selected:Boolean) =
    """<option value="${e(value)}" ${if(selected)"selected" else ""}>${e(label)}</option>"""
private fun alertsPage(rows:List<AlertRuleEntity>,settings:JsonObject,holdingRules:Set<Long>):String {
    val config = apiForm("/api/v1/settings",check("backgroundPushEnabled","启用后台价格提醒",settings.flag("backgroundPushEnabled",true))+
        check("tradingHoursOnlyAlerts","仅交易时段判断价格提醒",settings.flag("tradingHoursOnlyAlerts",true))+
        check("premarketBriefingNotifyEnabled","启用盘前简报消息",settings.flag("premarketBriefingNotifyEnabled",false)),"PATCH")
    fun form(a:AlertRuleEntity?):String {
        val types = AlertType.entries.filter { a == null || a.id !in holdingRules || it.name == a.alertType }
            .joinToString("") { option(it.name,it.label,it.name==a?.alertType) }
        return apiForm("/api/v1/alerts",hidden("id",a?.id ?: 0)+(if(a==null)input("symbol","证券代码") else hidden("symbol",a.symbol))+
            input("name","股票名称",a?.name)+"<label>类型<select name=\"alertType\">$types</select></label>"+
            input("thresholdValue","阈值",a?.thresholdValue ?: 0,"number")+input("cooldownMinutes","冷却分钟",a?.cooldownMinutes ?: 30,"number")+
            check("triggerOnce","触发一次后停用",a?.triggerOnce ?: true)+check("isEnabled","启用",a?.isEnabled ?: true))
    }
    return panel("服务器提醒设置",config)+panel("新建规则",form(null))+panel("规则列表",table(listOf("股票","规则","阈值","状态","操作"),rows.map {
        listOf(stock(it.name,it.symbol),e(AlertType.valueOf(it.alertType).shortBadge),e(it.thresholdValue),if(it.isEnabled)"启用" else "停用",
            details("编辑",form(it))+action("/api/v1/alerts/${it.id}","删除规则","DELETE",true))
    },"暂时没有提醒规则"))
}
private fun briefingPage(snapshot:PremarketBriefingSnapshot,industries:List<IndustryCatalogItem>,events:List<ParsedBriefingEvent>):String {
    val tags = table(listOf("持仓","主行业","关联主题"),snapshot.holdingComparisons.map { item ->
        val h = item.config
        val opts = option("","未指定",h.industryBkCode==null)+industries.joinToString("") { option(it.bkCode,it.name,it.bkCode==h.industryBkCode) }
        val industry = apiForm("/api/v1/briefing/industry",hidden("symbol",h.symbol)+"<label>行业<select name=\"bkCode\">$opts</select></label>")
        val themes = MacroTheme.entries.joinToString("") { t ->
            apiForm("/api/v1/briefing/theme",hidden("symbol",h.symbol)+hidden("theme",t.name),button=if(t in h.themes) "移除${t.label}" else "添加${t.label}")
        }
        listOf(stock(h.name,h.symbol),e(h.industryName ?: "未指定")+details("修改",industry),e(h.themes.joinToString("、"){it.label})+details("管理主题",themes))
    },"添加持仓后可以设置行业和主题")
    fun eventForm(item:ParsedBriefingEvent?):String {
        val themeInputs = MacroTheme.entries.joinToString("") { t -> """<label class="check"><input type="checkbox" name="themes" value="${t.name}" ${if(item?.themes?.contains(t)==true)"checked" else ""}>${e(t.label)}</label>""" }
        return apiForm("/api/v1/briefing/event"+(item?.let { "?key="+url(it.dedupeKey) } ?: ""),
            input("title","标题",item?.title)+input("dateIso","日期",item?.publishedDate,"date")+
            input("httpsUrl","原文 HTTPS 链接",item?.canonicalUrl,"url")+themeInputs,if(item==null)"POST" else "PUT")
    }
    val manual = events.filter { it.isManual }
    return panel("持仓行业与主题",tags)+panel("录入手工事件",eventForm(null))+
        panel("手工事件",table(listOf("标题","日期","操作"),manual.map {
            listOf(e(it.title),e(it.publishedDate),details("编辑",eventForm(it))+action("/api/v1/briefing/event?key="+url(it.dedupeKey),"删除事件","DELETE",true))
        },"暂时没有手工事件"))
}
private fun operations(status:JsonObject,devices:List<DeviceSession>):String {
    fun rows(key:String) = status.getAsJsonArray(key)?.map { it.asJsonObject }.orEmpty()
    fun stamp(o:JsonObject,key:String) = time(o.get(key)?.takeUnless { it.isJsonNull }?.asLong)
    val names = mapOf("alerts" to "提醒检查","briefing" to "盘前简报")
    val states = mapOf("idle" to "待运行","running" to "运行中","success" to "成功","failed" to "失败",
        "partial" to "部分成功","skipped" to "已跳过","interrupted" to "已中断")
    fun runs(key: String) = table(listOf("任务","状态","触发方式","开始","结束","结果"),rows(key).map {
        listOf(e(names[it.str("name")] ?: it.str("name")),e(states[it.str("state")] ?: it.str("state")),
            if(it.flag("manual",false)) "手动" else "定时",stamp(it,"startedAt"),stamp(it,"finishedAt"),e(it.str("detail")))
    },"暂无执行记录")
    val sources = (rows("sources")+rows("briefingSources")).distinctBy { it.str("sourceKey") }
    val sourceTable = table(listOf("数据源","最近尝试","最近成功","状态"),sources.map {
        listOf(e(it.str("displayName")),stamp(it,"lastAttemptAtMillis"),stamp(it,"lastSuccessAtMillis"),
            e(it.str("lastErrorMessage",if(it.flag("usedCachedFallback",false)) "使用缓存" else "正常")))
    },"首次采集后显示数据源状态")
    return panel("后台任务",action("/api/v1/jobs/alerts/run","运行提醒检查")+action("/api/v1/jobs/briefing/run","刷新盘前简报")+runs("jobs"))+
        panel("最近执行记录",runs("recentRuns"))+
        panel("数据源",sourceTable)+panel("已登录设备",table(listOf("设备","登录时间","到期时间","操作"),devices.map {
            listOf(e(it.label),time(it.createdAt),time(it.expiresAt),action("/admin/devices/${url(it.id)}/revoke","撤销设备登录",confirm=true))
        },"暂无已登录设备"))
}
