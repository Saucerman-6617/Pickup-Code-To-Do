package com.example.pickup.parse

/**
 * 内置规则表。规则顺序即优先级，随 APK 发布；
 * 任何规则改动都需要同步补充 test 目录下的 T01–T30 用例。
 *
 * 注意：本模块规则目前仅在 RuleManageActivity 用于"内置规则展示"（Y01 builtinRules 列表）。
 * 实际解析由 PickupParser 内部另一套正则完成。后续若想让 RuleSet 规则也参与解析，
 * 需在 PickupParser.extractCandidates 里接入 —— 现在改 RuleSet 不会影响解析结果。
 *
 * 分隔符统一覆盖三种横线：普通连字符 - (U+002D)、EN DASH – (U+2013)、EM DASH — (U+2014)。
 */
object RuleSet {

    const val VERSION = 2

    data class CodeRule(
        val id: String,
        val title: String,
        val regex: Regex,
        val codeGroup: Int = 1,
        val cabinetGroup: Int? = null,
        val stationGroup: Int? = null
    )

    data class TextRule(val id: String, val title: String, val regex: Regex)

    // 统一分隔符字符类：三种横线；注意不要用字符串模板 $H，Kotlin raw string 会直接套入
    private const val H_CHARS = "\\-–—"

    val CODE_RULES: List<CodeRule> = listOf(
        CodeRule(
            id = "Y01",
            title = "驿小哥格式",
            regex = Regex("""已到(.+?)[，,].*?凭(\d{1,2}[$H_CHARS]\d{1,2}[$H_CHARS]\d{1,2}[$H_CHARS]\d{4,6})"""),
            codeGroup = 2,
            stationGroup = 1
        ),
        CodeRule(
            id = "R01",
            title = "菜鸟驿站经典格式",
            regex = Regex("""凭\s*([A-Za-z0-9][A-Za-z0-9\-–—]{2,23})\s*到\s*(.{2,40}?)\s*取"""),
            codeGroup = 1,
            stationGroup = 2
        ),
        CodeRule(
            id = "R02",
            title = "显式取件码格式",
            regex = Regex("""(?:取件码|取货码|取件密码|取件码为|提取码|提货码)[：:\s（(【\[]*((?:[A-Za-z]{1,2}[\-–—])?\d{1,8}(?:[\-–—]\d{1,4}){0,3})"""),
            codeGroup = 1
        ),
        CodeRule(
            id = "R03",
            title = "丰巢柜机格式",
            regex = Regex("""(?:取件码|密码)[：:\s]*(\d{4,8}).{0,40}?((?:丰巢.{0,10}?柜|[A-Za-z]?\d{2,}号柜))"""),
            codeGroup = 1,
            cabinetGroup = 2
        ),
        CodeRule(
            id = "R04",
            title = "凭码取件格式",
            regex = Regex("""凭\s*([A-Za-z0-9][A-Za-z0-9\-–—]{2,23})\s*取"""),
            codeGroup = 1
        ),
        CodeRule(
            id = "R05",
            title = "区-排-序号格式",
            regex = Regex(
                """(?<![\dA-Za-z\-–—])([A-Za-z]?\d{1,3}[\-–—]\d{1,3}[\-–—]\d{1,3}[\-–—]\d{3,6}|[A-Za-z]?\d{1,3}[\-–—]\d{1,3}[\-–—]\d{3,6})(?![\dA-Za-z\-–—])"""
            ),
            codeGroup = 1
        )
    )

    val STATION_RULES: List<TextRule> = listOf(
        TextRule(
            id = "S01",
            title = "到站取件",
            regex = Regex("""(?:到达|到|至|暂存|存放|放置)\s*((?!凭)[^。；;\n]{2,40}?)\s*(?:取件|取|凭|$)""")
        ),
        TextRule(
            id = "S02",
            title = "驿站/代收点",
            regex = Regex("""([\u4e00-\u9fa5A-Za-z0-9（）()]{0,24}?(?:驿站|代收点|自提点|快递柜|熊猫柜|号柜|超市|便利店|小卖部|门卫室|支局|邮局|速递易|云柜|兔喜|快递点|服务点|服务站|社区点|取件点|邮政点|邮政局))""")
        ),
        TextRule(
            id = "S03",
            title = "丰巢柜名",
            regex = Regex("""(丰巢[^\s，。,；;]{0,12}?柜)""")
        )
    )

    val CABINET_RULES: List<TextRule> = listOf(
        TextRule(
            id = "C01",
            title = "货架/区号",
            regex = Regex("""(\d{1,2}\s*[区架]|[区架]\d{1,2})(?!\d)""")
        ),
        TextRule(
            id = "C02",
            title = "柜号",
            regex = Regex("""([A-Za-z]?\d{1,4}\s*号柜)""")
        )
    )

    val TAIL_RULES: List<TextRule> = listOf(
        TextRule(
            id = "R06",
            title = "运单尾号",
            regex = Regex("""(?:运单尾号|尾号|尾数|单号后\s*\d+\s*位)\s*(?:为|是)?\s*[：:『』【】\[(（\s]*([A-Za-z0-9]{3,6})(?!\d)""")
        )
    )

    val TRACKING_RULES: List<TextRule> = listOf(
        TextRule(
            id = "R07",
            title = "运单号（排除用）",
            regex = Regex("""(?:快递单号|运单号|运单|邮件|快递)\s*[：:]?\s*([A-Za-z0-9]{8,13})(?!\d)""")
        )
    )

    val COURIERS: List<String> = listOf(
        "顺丰", "中通", "圆通", "韵达", "申通", "百世", "极兔", "京东", "邮政", "EMS", "丰巢", "菜鸟"
    )

    /** 内置规则展示用（规则管理页） */
    fun builtinRules(): List<Pair<String, String>> = listOf(
        "Y01" to "驿小哥格式",
        "R01" to "菜鸟驿站经典格式",
        "R02" to "显式取件码格式",
        "R03" to "丰巢柜机格式",
        "R04" to "凭码取件格式",
        "R05" to "区-排-序号格式",
        "R06" to "运单尾号",
        "R07" to "运单号排除",
        "R08" to "快递公司识别"
    )
}
