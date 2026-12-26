package studio.nopen.editor.ui

import android.app.AlertDialog
import android.content.Context
import android.text.InputType
import android.view.View
import android.widget.EditText
import studio.nopen.editor.runtime.NetAllowRule

/**
 * Explicit consent dialog for `POLICY_REQUEST os:ag` (`--net-allow` equivalent).
 * Default posture is DENY (`NPA_DENIED`): never allows wildcard-all or empty allowlists.
 */
object NetworkPermissionDialog {
    fun confirm(
        context: Context,
        packageName: String,
        suggestedRules: List<NetAllowRule> = emptyList(),
        onAllow: (List<NetAllowRule>) -> Unit,
        onDeny: () -> Unit,
    ) {
        val field = EditText(context).apply {
            hint = "topluyo.com:443\n*.ornek.com:443"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            minLines = 3
            setText(suggestedRules.joinToString("\n") { it.format() })
        }
        val content = context.column().apply {
            setPadding(context.dp(20), context.dp(8), context.dp(20), 0)
            addView(
                context.label(
                    "$packageName paketi POLICY_REQUEST os:ag (ağ erişimi) istiyor.\n" +
                        "Yalnızca aşağıda açıkça listelenen alan adı ve portlara (--net-allow) izin verilir. " +
                        "Genel joker (*) yasaktır; reddedilirse paket NPA_DENIED ile güvenli durdurulur.",
                    13f,
                    Palette.muted,
                )
            )
            addView(
                context.label("İzin verilecek alan adı:port listesi (her satırda bir kural)", 12f, Palette.text).apply {
                    setPadding(0, context.dp(10), 0, context.dp(4))
                }
            )
            addView(field)
        }
        var decided = false
        val dialog = AlertDialog.Builder(context)
            .setTitle("Ağ İzni Onayı · os:ag")
            .setView(content)
            .setNegativeButton("Reddet") { _, _ ->
                if (!decided) {
                    decided = true
                    onDeny()
                }
            }
            .setPositiveButton("İzin Ver", null)
            .create()
        dialog.setOnCancelListener {
            if (!decided) {
                decided = true
                onDeny()
            }
        }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val parsed = runCatching { NetAllowRule.parseList(field.text.toString()) }
                val rules = parsed.getOrNull()
                if (rules == null) {
                    field.error = parsed.exceptionOrNull()?.localizedMessage ?: "Geçersiz alan adı:port kuralı."
                } else if (rules.isEmpty()) {
                    field.error = "En az bir alanadi:port kuralı girin veya Reddet’i seçin."
                } else {
                    decided = true
                    dialog.dismiss()
                    onAllow(rules)
                }
            }
        }
        dialog.show()
    }
}
