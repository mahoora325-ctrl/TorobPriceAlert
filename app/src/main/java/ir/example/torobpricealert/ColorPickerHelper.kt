package ir.example.torobpricealert

import android.content.Context
import androidx.appcompat.app.AlertDialog

/** نتیجه‌ی انتخاب کاربر از دیالوگ فروشگاه. */
data class VariantSelection(
    val trackAllColors: Boolean,
    val variant: ProductVariant?
)

object ColorPickerHelper {

    /**
     * اگر محصول بیش از یک فروشنده داشته باشد، دیالوگ انتخاب فروشگاه (به‌همراه گزینه‌ی
     * «همه‌ی فروشگاه‌ها») را نشان می‌دهد. اگر فقط یک فروشنده داشته باشد، دیالوگ
     * نشان داده نمی‌شود و مستقیم همان یک گزینه به callback داده می‌شود.
     */
    fun selectVariant(context: Context, variants: List<ProductVariant>, onSelected: (VariantSelection) -> Unit) {
        if (variants.size <= 1) {
            onSelected(VariantSelection(trackAllColors = false, variant = variants.firstOrNull()))
            return
        }

        val labels = mutableListOf("🏬 همه‌ی فروشگاه‌ها (پایش ارزان‌ترین قیمت)")
        for (v in variants) {
            val colorLabel = v.colorName ?: "ارزان‌ترین قیمت"
            val priceLabel = if (v.priceToman != null) "${PersianNumberUtils.formatToman(v.priceToman)} تومان" else "قیمت نامشخص"
            labels.add("$colorLabel — $priceLabel")
        }

        AlertDialog.Builder(context)
            .setTitle("این محصول چند فروشنده دارد؛ کدام را پایش کنیم؟")
            .setItems(labels.toTypedArray()) { _, which ->
                if (which == 0) {
                    onSelected(VariantSelection(trackAllColors = true, variant = null))
                } else {
                    onSelected(VariantSelection(trackAllColors = false, variant = variants[which - 1]))
                }
            }
            .setNegativeButton("انصراف", null)
            .show()
    }
}
