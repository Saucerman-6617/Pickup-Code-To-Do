package com.example.pickup.parse

/**
 * 内置规则展示目录与通用常量。
 *
 * 注意：这里只保留「内置规则展示列表」（规则管理页 Y01…R08）与承运商清单；
 * 实际解析逻辑（正则、优先级、置信度）统一在 [PickupParser] / [DeadlineParser] 内维护，
 * 避免出现「改 RuleSet 不生效」的双轨规则表。
 */
object RuleSet {

    val COURIERS: List<String> = listOf(
        "顺丰", "中通", "圆通", "韵达", "申通", "百世", "极兔", "京东", "邮政", "EMS", "丰巢", "菜鸟"
    )

    /** 内置规则展示用（规则管理页，只读展示；不参与实际解析） */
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
