package terminal

import com.example.data.local.WatchlistEntity
import com.example.domain.starter.StarterRules

private fun se(value: Any?) = value?.toString().orEmpty().replace("&", "&amp;").replace("<", "&lt;")
    .replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;")

internal fun starterPanel(watchlist: List<WatchlistEntity>): String {
    val definition = StarterRules.definition()
    val clauses = definition.clauses.joinToString("") { "<li><strong>${se(it.title)}</strong><p>${se(it.body)}</p></li>" }
    val sources = definition.sources.joinToString(" · ") {
        "<a href=\"${se(it.url)}\" target=\"_blank\" rel=\"noopener noreferrer\">${se(it.title)}</a>"
    }
    val options = watchlist.joinToString("") { "<option value=\"${se(it.symbol)}\">${se(it.name)}</option>" }
    fun money(name: String, label: String, hint: String) = """<label>${se(label)}
        <input name="$name" inputmode="decimal" autocomplete="off" maxlength="30" placeholder="请明确填写；没有则填0">
        <small>${se(hint)}</small></label>"""
    return """<section class="panel starter-panel" aria-labelledby="starter-title">
        <p class="eyebrow">给还没有自己规则的你 · 仅模拟练习</p>
        <h2 id="starter-title">先有一套起步规则</h2><p>${se(definition.introduction)}</p>
        <div class="starter-version">${se(definition.title)} <small>${se(definition.version)} · 参数待验证</small></div>
        <details class="coach-details"><summary>读懂五个问题：选什么、何时买卖、买多少、怎样买</summary>
            <ol class="starter-rule-list">$clauses</ol>
            <p class="coach-note">MA20/MA60分别是最近20/60个完整交易日的平均收盘价。突破前20日高点，是超过此前20个交易日的最高价，不把今天算在“此前”里。
            2R目标指计划赚取两份买价与止损差额；它不代表两倍收益或必定达到。</p>
            <p class="starter-sources">$sources</p></details>
        <details class="coach-details"><summary>检查一只股票，计算模拟额度</summary>
            <p class="coach-note">可选已有自选股，也可输入代码。条件未满足就等待；数据缺失会明确列出。
            资金留空仍可查看观察结果，补齐必要核对后才会提供计划草稿。这里没有接入券商购买力。</p>
            <form id="starter-form" class="coach-form">
                <label class="wide">股票代码（沪深普通主板）<input name="symbol" list="starter-symbols" required autocomplete="off" maxlength="12" placeholder="例如600000，或选择自选股"></label>
                <datalist id="starter-symbols">$options</datalist>
                ${money("equity", "模拟账户净值（元）", "本练习只计算现金和股票：净值 = 可用现金 + 股票总市值。")}
                ${money("cash", "模拟可用现金（元）", "不能用总资产替代可用于买入的现金。")}
                ${money("investedValue", "模拟股票总市值（元）", "按当前价格估算；没有股票请明确填0。")}
                ${money("sameStockValue", "这只股票已有的模拟市值（元）", "已有同票持仓时，本版本不追加买入。")}
                ${money("costBuffer", "本次费用与滑点缓冲（元）", "估计买卖费用及成交偏差；仅练习可填自己的假设值，复盘再核对实际费用。")}
                <div class="wide starter-confirmations">
                    <label class="check"><input type="checkbox" name="fundamentalsConfirmed"><span>我已看懂主营业务，核对近三年归母净利润均为正、最近年经营现金流为正，并阅读最新公告；没有发现尚未核实的重大风险。</span></label>
                    <label class="check"><input type="checkbox" name="tradabilityConfirmed"><span>我已通过券商核对交易状态；新买入须为普通主板、非风险警示/退市/停牌/特殊上市期。从信号日或原计划价格所依据的日期起，没有发生改变每股价格口径的除权除息、送转等公司行动。发生过或无法确认时保持未勾选，执行前仍核对价格与可卖股数。</span></label>
                    <p class="coach-note">以上为人工核对，不是软件已取得财报或交易状态。不了解或无法确认时，请保持未勾选。</p>
                </div>
                <div class="wide"><button class="primary" type="submit">检查条件与额度</button></div>
            </form>
            <p id="starter-feedback" role="status" class="coach-note" hidden></p>
            <div id="starter-result" class="starter-result" hidden></div>
        </details>
    </section>"""
}
