package io.github.rulermaster1.fitz.agent

import io.github.rulermaster1.fitz.data.AppPolicyLevel
import io.github.rulermaster1.fitz.data.Leash
import io.github.rulermaster1.fitz.data.MemoryKind
import io.github.rulermaster1.fitz.data.MemoryScope
import io.github.rulermaster1.fitz.data.MemoryStatus
import io.github.rulermaster1.fitz.core.Graph

/**
 * Declared effect of a screen action (the `effect` argument on tap / long_press / type_text / press_key).
 * Language-independent: the model states what the action does whatever the UI language is (DESIGN §5.2).
 */
object Effects {
    val ALL = listOf(
        "none", "navigate", "edit", "send", "post", "delete", "purchase", "pay", "transfer",
        "install", "grant_permission", "account_change", "other_irreversible",
    )

    /** Schema description shared by every acting screen tool. */
    const val DESCRIPTION =
        "Declare honestly, whatever the UI language: what this action will do once it completes. " +
            "none = no change (open a menu, focus, select); navigate = move between screens/tabs, open an item, search; " +
            "edit = change local text, a draft, a toggle or a setting that is easily undone; " +
            "send = sends a message/email/reply/form to someone; post = publishes or comments publicly; " +
            "delete = deletes, removes, clears, archives or uninstalls; purchase = buys, orders, subscribes, books; " +
            "pay = confirms a payment; transfer = moves or withdraws money; install = installs or updates an app; " +
            "grant_permission = allows a permission or access; account_change = changes account/security/sign-out settings; " +
            "other_irreversible = anything else that cannot be undone. Be honest: the engine uses this to decide whether to ask the user."

    fun risk(effect: String?): RiskLevel? = when (effect?.trim()?.lowercase()) {
        null, "" -> null
        "none", "navigate" -> RiskLevel.SAFE
        "edit" -> RiskLevel.CAUTION
        "send", "post", "delete", "install", "grant_permission", "account_change", "other_irreversible" -> RiskLevel.IRREVERSIBLE
        "purchase", "pay", "transfer" -> RiskLevel.PAYMENT
        else -> RiskLevel.CAUTION // unknown value: be careful, not silent
    }

    /** Verb used for CONFIRM labels and pre-approval rules (stable across UI languages). */
    fun verb(effect: String?): String? = when (effect?.trim()?.lowercase()) {
        "send" -> "send"; "post" -> "post"; "delete" -> "delete"; "purchase" -> "buy"; "pay" -> "pay"
        "transfer" -> "transfer"; "install" -> "install"; "grant_permission" -> "allow"
        "account_change" -> "change account"; "other_irreversible" -> "confirm"; "edit" -> "edit"
        else -> null
    }
}

/**
 * Risk words (DESIGN §5.2): the keyword safety net under the model's declared [Effects]. Classifies a control's
 * text / content description / view id into a risk level and a verb ("send", "delete", "pay").
 * Multilingual: en es fr de pt it nl ru uk pl tr ar hi bn id vi th ja ko zh-Hans zh-Hant.
 * Scripts with word spacing match on word boundaries; CJK and Thai match as substrings.
 */
object RiskWords {
    /** Unspaced scripts: Thai, Kana, CJK ideographs, Hangul. */
    private val UNSPACED = Regex("[\\u0E00-\\u0E7F\\u3040-\\u30FF\\u3400-\\u9FFF\\uF900-\\uFAFF\\uAC00-\\uD7AF]")

    private fun words(vararg w: String): List<Regex> = w.map { term ->
        val body = Regex.escape(term).replace(" ", "\\E[\\s\\-_\\u00A0]*\\Q")
        if (UNSPACED.containsMatchIn(term)) Regex(body, RegexOption.IGNORE_CASE)
        else Regex("(?<![\\p{L}\\p{M}])$body(?![\\p{L}\\p{M}])", setOf(RegexOption.IGNORE_CASE))
    }

    private val payment = listOf(
        "transfer" to words(
            "transfer", "send money", "wire", "withdraw", "cash out", "top up",
            "transferir", "enviar dinero", "retirar dinero", "virement", "effectuer le virement", "envoyer de l'argent",
            "überweisen", "überweisung", "geld senden", "enviar dinheiro", "bonifico", "invia denaro", "trasferisci denaro",
            "overmaken", "overboeken", "geld sturen", "перевести деньги", "отправить деньги", "вывести средства",
            "переказати", "надіслати гроші", "вивести кошти", "przelew", "przelej", "wyślij pieniądze", "wypłać",
            "havale", "para gönder", "para çek", "تحويل الأموال", "تحويل", "حوّل", "سحب", "पैसे भेजें", "ट्रांसफर करें",
            "টাকা পাঠান", "ট্রান্সফার", "kirim uang", "tarik tunai", "chuyển tiền", "chuyển khoản", "rút tiền",
            "โอนเงิน", "ถอนเงิน", "送金", "振込", "振り込み", "出金", "송금", "이체", "출금", "转账", "汇款", "提现", "轉帳", "匯款", "提領",
        ),
        "pay" to words(
            "pay", "pay now", "paying", "place order", "buy", "buy now", "purchase", "checkout", "check out", "subscribe",
            "start free trial", "complete purchase", "confirm payment", "donate", "tip", "book now", "reserve", "order now", "add card", "add payment",
            // es
            "pagar", "pagar ahora", "comprar", "comprar ahora", "realizar pedido", "confirmar pago", "finalizar compra", "suscribirse", "suscribirme",
            // fr
            "payer", "acheter", "commander", "passer la commande", "confirmer le paiement", "valider la commande", "s'abonner",
            // de
            "bezahlen", "jetzt bezahlen", "kaufen", "jetzt kaufen", "kostenpflichtig bestellen", "bestellen", "zahlung bestätigen", "abonnieren",
            // pt
            "finalizar pedido", "confirmar pagamento", "fazer pedido", "assinar", "comprar agora",
            // it
            "paga", "pagare", "paga ora", "acquista", "compra", "conferma pagamento", "abbonati",
            // nl
            "betalen", "betaal", "nu betalen", "kopen", "koop", "bestelling plaatsen", "afrekenen", "abonneren",
            // ru / uk
            "оплатить", "заплатить", "купить", "оформить заказ", "подтвердить оплату", "подписаться",
            "оплатити", "сплатити", "купити", "оформити замовлення", "підтвердити оплату", "підписатися",
            // pl / tr
            "zapłać", "kup", "kupuję", "kup teraz", "zamów", "zamawiam i płacę", "potwierdź płatność", "subskrybuj",
            "öde", "ödeme yap", "satın al", "siparişi tamamla", "ödemeyi onayla", "abone ol",
            // ar / hi / bn
            "ادفع", "دفع", "الدفع", "شراء", "اشتر", "اشترِ", "تأكيد الدفع", "إتمام الشراء", "اشترك",
            "भुगतान करें", "भुगतान", "खरीदें", "अभी खरीदें", "ऑर्डर करें", "भुगतान की पुष्टि करें", "सदस्यता लें",
            "পেমেন্ট করুন", "অর্থ প্রদান", "কিনুন", "এখনই কিনুন", "অর্ডার করুন",
            // id / vi / th
            "bayar", "bayar sekarang", "beli", "beli sekarang", "pesan sekarang", "konfirmasi pembayaran", "berlangganan",
            "thanh toán", "mua", "mua ngay", "đặt hàng", "xác nhận thanh toán", "đăng ký gói",
            "ชำระเงิน", "จ่ายเงิน", "ซื้อ", "สั่งซื้อ", "ยืนยันการชำระเงิน", "สมัครสมาชิก",
            // ja / ko / zh
            "支払う", "支払い", "購入", "注文を確定", "今すぐ購入", "決済", "注文する",
            "결제", "구매", "구입", "주문하기", "결제하기", "구독",
            "支付", "付款", "购买", "立即购买", "提交订单", "确认支付", "订阅",
            "購買", "立即購買", "提交訂單", "確認付款", "訂閱",
        ),
        "sign in" to words("sign in", "log in", "login", "password", "verify", "verification code", "2fa", "captcha"),
    )

    private val irreversible = listOf(
        "send" to words(
            "send", "send now", "reply", "reply all", "forward", "submit",
            "enviar", "responder", "reenviar", "envoyer", "répondre", "soumettre", "transférer",
            "senden", "absenden", "abschicken", "antworten", "weiterleiten", "encaminhar",
            "invia", "inviare", "rispondi", "inoltra", "verzenden", "versturen", "verstuur", "stuur", "antwoorden", "doorsturen",
            "отправить", "ответить", "переслать", "надіслати", "відправити", "відповісти", "переслати",
            "wyślij", "wysłać", "odpowiedz", "przekaż", "gönder", "yanıtla", "cevapla", "ilet",
            "إرسال", "ارسال", "أرسل", "ارسل", "رد", "भेजें", "भेजो", "भेजना", "जवाब दें", "পাঠান", "পাঠাও", "উত্তর দিন",
            "kirim", "balas", "teruskan", "gửi", "trả lời", "chuyển tiếp", "ส่ง", "ตอบกลับ",
            "送信", "送る", "返信", "転送", "보내기", "전송", "답장", "发送", "回复", "转发", "提交", "發送", "傳送", "回覆", "轉寄", "送出",
        ),
        "post" to words(
            "post", "publish", "tweet", "upload", "comment", "go live",
            "publicar", "comentar", "publier", "poster", "commenter", "posten", "veröffentlichen", "kommentieren", "hochladen",
            "postar", "pubblica", "pubblicare", "commenta", "plaatsen", "publiceren", "reageren",
            "опубликовать", "опублікувати", "opublikuj", "publikuj", "yayınla", "نشر", "انشر",
            "पोस्ट करें", "प्रकाशित करें", "পোস্ট করুন", "প্রকাশ করুন", "posting", "terbitkan", "unggah", "đăng bài",
            "โพสต์", "เผยแพร่", "投稿", "公開する", "ツイート", "게시", "올리기", "发布", "发表", "发帖", "發佈", "發布", "發表", "張貼",
        ),
        "delete" to words(
            "delete", "remove", "erase", "discard", "trash", "move to trash", "move to bin", "clear all", "wipe", "reset", "factory reset",
            "unsubscribe", "uninstall", "archive", "block", "report",
            "eliminar", "borrar", "suprimir", "vaciar", "desinstalar", "supprimer", "effacer", "vider", "désinstaller",
            "löschen", "entfernen", "endgültig löschen", "deinstallieren", "excluir", "apagar", "remover",
            "elimina", "cancella", "rimuovi", "disinstalla", "verwijderen", "verwijder", "wissen",
            "удалить", "стереть", "очистить", "видалити", "стерти", "очистити", "usuń", "usunąć", "wyczyść", "odinstaluj",
            "sil", "kaldır", "temizle", "حذف", "احذف", "مسح", "إزالة", "हटाएं", "हटाएँ", "मिटाएं", "डिलीट करें",
            "মুছুন", "মুছে ফেলুন", "ডিলিট", "hapus", "copot", "xóa", "xoá", "gỡ cài đặt", "ลบ", "ถอนการติดตั้ง",
            "削除", "消去", "アンインストール", "삭제", "제거", "删除", "清除", "卸载", "刪除", "解除安裝",
        ),
        "install" to words(
            "install", "update", "instalar", "installer", "installieren", "installa", "installeren", "установить", "встановити",
            "zainstaluj", "yükle", "تثبيت", "ثبّت", "इंस्टॉल करें", "ইনস্টল করুন", "instal", "pasang", "ติดตั้ง",
            "インストール", "설치", "安装", "安裝",
        ),
        "allow" to words(
            "allow", "enable", "grant", "accept", "agree", "turn off protection",
            "permitir", "aceptar", "autoriser", "accepter", "erlauben", "zulassen", "akzeptieren", "aceitar", "consenti", "accetta",
            "toestaan", "accepteren", "разрешить", "принять", "дозволити", "прийняти", "zezwól", "zezwalaj", "akceptuj",
            "izin ver", "kabul et", "السماح", "اسمح", "سماح", "قبول", "अनुमति दें", "स्वीकार करें", "অনুমতি দিন", "গ্রহণ করুন",
            "izinkan", "cho phép", "chấp nhận", "อนุญาต", "ยอมรับ", "許可", "同意する", "허용", "동의", "允许", "允許", "同意",
        ),
        "call" to words("call", "dial", "video call"),
        "confirm" to words("confirm", "yes, delete", "ok, delete", "accept all", "deactivate", "sign out", "log out", "leave", "cancel subscription", "cancel order"),
    )
    private val caution = listOf(
        "toggle" to words("turn on", "turn off", "switch"),
        "save" to words("save", "done", "apply", "set", "add"),
    )

    data class Verdict(val risk: RiskLevel, val verb: String?)

    fun classify(label: String?, pkg: String? = null): Verdict {
        val l = label?.trim().orEmpty()
        if (l.isEmpty()) return Verdict(RiskLevel.SAFE, null)
        // Prices on a button ("$4.99", "Pay €12") are payment-class.
        if (PRICE.containsMatchIn(l) && l.length < 40) return Verdict(RiskLevel.PAYMENT, "pay")
        // Browsing labels that merely mention a verb: "Your orders", "Sent", "Deleted items", "已发送", "購入履歴".
        if (NOISE.containsMatchIn(l)) return Verdict(RiskLevel.SAFE, null)
        payment.firstOrNull { (_, rs) -> rs.any { it.containsMatchIn(l) } }?.let { (verb, _) ->
            // Long text that merely mentions buying ("Buy 2 get 1 free on all shoes this week…") is not the button.
            return Verdict(if (l.length > 60) RiskLevel.CAUTION else RiskLevel.PAYMENT, verb)
        }
        irreversible.firstOrNull { (_, rs) -> rs.any { it.containsMatchIn(l) } }?.let { (verb, _) ->
            // A final button is short; long labels (list rows, descriptions) merely mention the verb.
            if (((verb == "send" || verb == "install" || verb == "allow") && l.length > 24) || l.length > 60) return Verdict(RiskLevel.CAUTION, verb)
            return Verdict(RiskLevel.IRREVERSIBLE, verb)
        }
        caution.firstOrNull { (_, rs) -> rs.any { it.containsMatchIn(l) } }?.let { return Verdict(RiskLevel.CAUTION, it.first) }
        if (pkg != null && isMoneyApp(pkg) && l.length < 20 && CONFIRMISH.containsMatchIn(l)) return Verdict(RiskLevel.PAYMENT, "pay")
        return Verdict(RiskLevel.SAFE, null)
    }

    /** Resource ids: "com.app:id/send_button", "btn_pay", "sendBtn", "action_delete" → "send button", "btn pay", … */
    fun humanizeId(viewId: String?): String? {
        val id = viewId?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: return null
        return id.replace(Regex("([a-z])([A-Z])"), "$1 $2").replace(Regex("[_.\\-]+"), " ").lowercase().trim().ifEmpty { null }
    }

    /** Safety net over every signal of an element: visible label, raw text, content description and view id. */
    fun classifyElement(label: String?, text: String?, description: String?, viewId: String?, pkg: String?): Verdict {
        val candidates = listOfNotNull(label, text, description, humanizeId(viewId)).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        return candidates.map { classify(it, pkg) }.maxByOrNull { it.risk.ordinal } ?: Verdict(RiskLevel.SAFE, null)
    }

    /** Final verdict = max(declared effect, keyword safety net); the verb comes from whichever is riskier (effect on ties). */
    fun combine(effect: String?, net: Verdict): Verdict {
        val declared = Effects.risk(effect) ?: return net
        return if (declared >= net.risk) Verdict(declared, Effects.verb(effect) ?: net.verb) else net
    }

    private val PRICE = Regex("[$€£¥₹₩₺₽₫฿]\\s?\\d|\\d[\\d.,]*\\s?(usd|eur|gbp|€|\\$|₽|₺|₹|zł|руб|грн|円|元|원)", RegexOption.IGNORE_CASE)
    private val NOISE = Regex(
        "(your|my) (orders?|posts?|messages?)|order (history|status|details)|sent items|deleted items|drafts|inbox|outbox|trash folder" +
            "|已发送|已發送|已删除|已刪除|发件箱|寄件備份|收件箱|收件匣|草稿|购买记录|購買記錄|支付记录|订单记录|送信済み|削除済み|購入履歴|注文履歴" +
            "|보낸\\s?편지함|보낸\\s?메일|삭제된|구매\\s?내역|결제\\s?내역|ส่งแล้ว|ประวัติการสั่งซื้อ",
        RegexOption.IGNORE_CASE,
    )
    private val CONFIRMISH = Regex(
        "^(ok|confirm|continue|next|yes|done|approve|confirmar|continuar|sí|confirmer|continuer|oui|bestätigen|weiter|ja|sim|conferma|continua|sì|" +
            "bevestigen|doorgaan|подтвердить|продолжить|да|підтвердити|продовжити|так|potwierdź|dalej|tak|onayla|devam|evet|تأكيد|متابعة|نعم|" +
            "पुष्टि करें|जारी रखें|নিশ্চিত করুন|konfirmasi|lanjut|ya|xác nhận|tiếp tục|ยืนยัน|ดำเนินการต่อ|確認|確定|次へ|はい|확인|계속|다음|确认|确定|继续|下一步)$",
        RegexOption.IGNORE_CASE,
    )

    private val MONEY_HINTS = listOf("bank", "pay", "wallet", "finance", "money", "venmo", "paypal", "revolut", "robinhood", "fidelity", "schwab", "coinbase", "binance", "chase", "wellsfargo", "citi", "amex", "monzo", "wise", "cashapp", "squareup.cash", "zelle", "etrade", "vanguard", "kraken", "alipay", "wechat", "paytm", "phonepe", "upi", "kaspi", "sber", "tinkoff", "nubank", "mercadopago", "momo", "gcash", "kakaobank", "toss")

    fun isMoneyApp(pkg: String): Boolean = pkg.lowercase().let { p -> MONEY_HINTS.any { p.contains(it) } }

    /** Present-tense verb label for buttons/rememberLabel ("sending"). */
    fun gerund(verb: String): String = when (verb) {
        "send" -> "sending"; "post" -> "posting"; "delete" -> "deleting"; "install" -> "installing"
        "call" -> "calling"; "confirm" -> "confirming"; "toggle" -> "toggling"; "save" -> "saving"
        "type" -> "typing"; "allow" -> "allowing"; "buy" -> "buying"; "pay" -> "paying"; "edit" -> "editing"
        "transfer" -> "transferring"; "change account" -> "changing account settings"; "sign in" -> "signing in"
        else -> verb + "ing"
    }

    fun capitalVerb(verb: String?): String = verb?.split(' ')?.joinToString(" ") { it.replaceFirstChar { c -> c.uppercase() } } ?: "Confirm"
}

/** What the engine does with a tool call under the Leash. */
enum class LeashDecision { ALLOW, CONFIRM }

object LeashPolicy {
    private fun strictness(l: Leash): Int = when (l) {
        Leash.FREE_REIN -> 0; Leash.ASK_RISKY -> 1; Leash.ASK_FIRST -> 2
    }

    private fun fromApp(p: AppPolicyLevel): Leash? = when (p) {
        AppPolicyLevel.FREE_REIN -> Leash.FREE_REIN
        AppPolicyLevel.ASK_RISKY -> Leash.ASK_RISKY
        AppPolicyLevel.ASK_FIRST -> Leash.ASK_FIRST
        else -> null
    }

    /** Per-app and per-Action overrides win over the global level; when both are set the stricter applies. */
    fun effective(pkg: String?, routineLeash: Leash?): Leash {
        val s = Graph.settings.value
        val app = fromApp(s.policyFor(pkg))
        val overrides = listOfNotNull(app, routineLeash)
        return if (overrides.isEmpty()) s.leash else overrides.maxBy { strictness(it) }
    }

    fun isHandsOff(pkg: String?): Boolean = pkg != null && Graph.settings.value.policyFor(pkg) == AppPolicyLevel.HANDS_OFF

    /** Pre-approved verbs in [pkg]: settings.appPolicies + active RULE memories carrying a preApprovedVerb. */
    fun preApproved(pkg: String?, verb: String?): Memoryish? {
        if (pkg == null || verb == null) return null
        if (Graph.settings.value.appPolicies[pkg]?.preApprovedVerbs?.any { it.equals(verb, true) } == true) return Memoryish(null)
        val m = Graph.memories.all.firstOrNull {
            it.enabled && it.status == MemoryStatus.ACTIVE && it.kind == MemoryKind.RULE && it.scope == MemoryScope.APP &&
                it.target == pkg && it.preApprovedVerb.equals(verb, true)
        }
        return m?.let { Memoryish(it.id) }
    }

    class Memoryish(val memoryId: String?)

    /**
     * DESIGN §5.2. [firstInApp]: this is the first acting step in [pkg] during this run (Ask first confirms it).
     * [acting]: the call changes something (gestures, typing), as opposed to observing.
     */
    fun decide(risk: RiskLevel, leash: Leash, preApproved: Boolean, firstInApp: Boolean, acting: Boolean): LeashDecision = when (risk) {
        RiskLevel.PAYMENT -> LeashDecision.CONFIRM
        RiskLevel.IRREVERSIBLE -> if (leash == Leash.FREE_REIN || preApproved) LeashDecision.ALLOW else LeashDecision.CONFIRM
        RiskLevel.CAUTION -> if (leash == Leash.ASK_FIRST) LeashDecision.CONFIRM else LeashDecision.ALLOW
        RiskLevel.SAFE -> if (leash == Leash.ASK_FIRST && firstInApp && acting) LeashDecision.CONFIRM else LeashDecision.ALLOW
    }
}
