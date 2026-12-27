package com.example.pickup.data

import androidx.annotation.DrawableRes
import com.example.pickup.R

/**
 * 包裹类型图标注册表（12 个：默认 + 11 个物品类型）。
 * - [key] 为持久化标识，写入 pickup_items.iconId；null 表示默认（未选择）
 * - 颜色为 ARGB，浅色模式用 700 系、深色模式用高亮系，由 UI 层按当前主题取用
 */
enum class ParcelIcon(
    val key: String,
    val label: String,
    val iconParkName: String,
    @DrawableRes val iconRes: Int,
    val colorLight: Long,
    val colorDark: Long
) {
    DEFAULT("default", "默认", "express-delivery", R.drawable.ic_parcel_default, 0xFF475569L, 0xFF94A3B8L),
    FRESH("fresh", "生鲜", "leaf", R.drawable.ic_parcel_fresh, 0xFF15803DL, 0xFF4ADE80L),
    DOCUMENT("document", "文件", "file-text", R.drawable.ic_parcel_document, 0xFF1D4ED8L, 0xFF7AA7FFL),
    DIGITAL("digital", "数码", "phone", R.drawable.ic_parcel_digital, 0xFF6D28D9L, 0xFFA78BFAL),
    CLOTHES("clothes", "服饰", "t-shirt", R.drawable.ic_parcel_clothes, 0xFFC2410CL, 0xFFFDBA74L),
    MEDICINE("medicine", "药品", "pills", R.drawable.ic_parcel_medicine, 0xFFDC2626L, 0xFFFF8A8AL),
    DAILY("daily", "日用", "bottle-two", R.drawable.ic_parcel_daily, 0xFF0E7490L, 0xFF4DD4E8L),
    SNACK("snack", "零食", "candy", R.drawable.ic_parcel_snack, 0xFFBE185DL, 0xFFF9A8D4L),
    GIFT("gift", "礼品", "gift-box", R.drawable.ic_parcel_gift, 0xFFB45309L, 0xFFFBBF24L),
    BULKY("bulky", "大件", "sofa", R.drawable.ic_parcel_bulky, 0xFF78350FL, 0xFFD6A480L),
    BEAUTY("beauty", "美妆", "lipstick", R.drawable.ic_parcel_beauty, 0xFFA21CAFL, 0xFFF0ABFCL),
    PET("pet", "宠物", "dog", R.drawable.ic_parcel_pet, 0xFFA16207L, 0xFFFACC15L);

    companion object {
        /** 解析持久化 key：null、空串、未知/已下线 key 一律回退默认 */
        fun byKey(key: String?): ParcelIcon = entries.firstOrNull { it.key == key } ?: DEFAULT

        /** 写入数据库的值：默认返回 null，其余返回 key */
        fun persistKey(icon: ParcelIcon): String? = icon.key.takeIf { icon != DEFAULT }
    }
}
