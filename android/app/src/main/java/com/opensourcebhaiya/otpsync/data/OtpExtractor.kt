package com.opensourcebhaiya.otpsync.data

import android.content.Context

data class ExtractionResult(
    val code: String,
    val expiresAt: Long?
)

object OtpExtractor {

    // Comprehensive multi-lingual genuine trigger phrases that confirm this message actually contains an OTP
    private val genuineOtpKeywords = listOf(
        // English
        "otp", "aotp", "passcode", "use otp", "enter otp", "the otp", "secret otp",
        "verification code", "one-time code", "one time code", "one-time password", "one time password",
        "security code", "access code", "login code", "sign-in code", "sign in code", 
        "auth code", "authentication code", "confirmation code", "secret code",
        "single-use code", "single use code", "otp is", "aotp is", "otp for", "aotp for",
        "otp:", "otp -", "aotp:", "otp code", "your otp", "your otp is", "your code", "code is", "code:",
        "use this code", "enter this code", "enter the code", "use the code", "code to sign in",
        "code to log in", "code to verify", "code valid", "valid code", "your code is", "your code:", "pin is",
        "your pin", "secret pin", "temporary password", "delivery otp", "pickup otp",
        "verification pin", "security pin", "login otp", "signin otp", "sign-in otp", "verification otp",
        "security otp", "bank otp", "transaction otp", "copy otp", "copy code", "copy pin",
        "account verification", "account verification code", "verify your account", "verify your access",
        "here's your security code", "here is your security code", "here's your verification code", "here is your verification code",
        "security request", "verification pin",
        "login pin", "auth pin", "passcode is", "one-time pin", "one time pin", "temporary pin",
        "2fa code", "2-factor code", "two-factor", "two factor", "mfa code", "multi-factor",
        "here is your code", "here is your otp", "uber code", "uber otp",
        // Spanish (Español)
        // Spanish (Español)
        "código de verificación", "codigo de verificacion", "código de seguridad", "codigo de seguridad",
        "código de confirmación", "codigo de confirmacion", "código de acceso", "codigo de acceso",
        "código de entrega", "codigo de entrega", "código de recogida", "codigo de recogida",
        "clave de seguridad", "clave de confirmación", "clave de verificacion", "clave de verificación",
        "clave dinámica", "clave dinamica", "clave de firma", "clave de acceso",
        "contraseña de un solo uso", "su código es", "tu código es", "su codigo es", "tu codigo es",
        "su código de", "tu código de", "código otp", "codigo otp",
        "use el código", "use el codigo", "utilice el código", "utilice el codigo", "ingrese el código", "ingrese el codigo",
        "código para autorizar", "codigo para autorizar", "el código para autorizar", "el codigo para autorizar",
        "código de validación", "codigo de validacion", "código de autenticación", "codigo de autenticacion",
        // French (Français)
        "code de vérification", "code de verification", "code de sécurité", "code de securite",
        "code de confirmation", "code de connexion", "code d'accès", "code d'activation",
        "code d'autorisation", "code de validation", "code de retrait", "code de livraison",
        "code sms", "votre code sms", "code d'authentification",
        "mot de passe à usage unique", "mot de passe a usage unique", "mot de passe temporaire",
        "votre code est", "votre code de", "utilisez le code", "entrez le code",
        // German (Deutsch)
        "verifizierungscode", "sicherheitscode", "bestätigungscode", "bestatigungscode",
        "aktivierungscode", "freigabecode", "abholcode", "liefercode", "buchungscode", "autorisierungscode",
        "einmalpasswort", "einmalkennwort", "ihr code lautet", "ihr sicherheitscode", "ihr bestätigungscode",
        "ihr einmalcode", "sicherheitsschlüssel",
        "smstan", "sms-tan", "tan", "mobiletan", "pushtan", "ihre tan", "ihre smstan", "ihre tan lautet", "ihre smstan lautet", "einmal-code", "einmal-tan",
        // Portuguese (Português)
        "código de verificação", "codigo de verificacao", "código de segurança", "codigo de seguranca",
        "código de confirmação", "codigo de confirmacao", "senha de uso único", "senha de uso unico",
        "código de autorização", "codigo de autorizacao", "código de validação", "código sms", "codigo sms",
        "senha descartável", "senha descartavel", "código temporário", "código de uso único",
        "chave de segurança", "chave de seguranca", "código de entrega", "código de levantamento", "código de recolha",
        "seu código é", "seu codigo e", "código de acesso", "use a senha de uso único", "use o código",
        // Italian (Italiano)
        "codice di verifica", "codice di sicurezza", "codice di conferma", "codice di accesso",
        "codice di autorizzazione", "codice di consegna", "codice di ritiro", "codice dispositivo",
        "codice sms", "codice usa e getta", "password usa e getta", "codice temporaneo", "codice di autenticazione",
        "il tuo codice è", "il tuo codice e", "il tuo codice:", "password monouso",
        // Russian (Русский)
        "код подтверждения", "проверочный код", "код безопасности", "одноразовый пароль", "одноразовый код",
        "смс-код", "смс код", "код из смс", "код для входа", "пароль для входа", "пароль из смс",
        "код для подтверждения", "код получения", "код выдачи", "код доступа", "код операции",
        "ваш код:", "ваш проверочный код", "код авторизации",
        // Arabic (العربية)
        "رمز التحقق", "رمز التأكيد", "رمز الأمان", "كلمة مرور لمرة واحدة", "كلمة المرور لمرة واحدة",
        "رمز الدخول", "رمز تسجيل الدخول", "رمز التفعيل", "رمز السري", "رمز لمرة واحدة",
        "رمزك هو", "كود التأكيد", "كود التحقق", "كود الأمان", "كود الدخول", "كود التفعيل",
        // Chinese (中文)
        "验证码", "驗證碼", "确认码", "確認碼", "安全码", "安全碼",
        "动态口令", "动态密码", "動態密碼", "您的验证码", "取件码", "提货码", "取件验证码", "核验验证码",
        "短信验证码", "短信驗證碼", "登录验证码", "登錄驗證碼", "授权码", "一次性密码", "核验码", "激活码",
        // Japanese (日本語)
        "セキュリティ認証コード", "セキュリティ認証", "認証コード", "確認コード", "セキュリティコード", "ワンタイムパスワード",
        "認証番号", "確認番号", "SMS認証コード", "ワンタイム認証コード", "ログイン認証コード",
        "コードは", "ガードコード", "Steam ガード", "配達コード", "本人確認コード", "アクセスコード", "暗証番号",
        // Korean (한국어)
        "인증번호", "인증코드", "보안코드", "확인코드", "승인번호", "일회용 비밀번호", "일회용 인증번호",
        "SMS 인증번호", "로그인 인증번호", "본인확인 인증번호", "휴대폰 인증번호", "보안번호",
        // Hindi & Hinglish (हिंदी)
        "ओटीपी", "सत्यापन कोड", "सुरक्षा कोड", "गुप्त कोड", "प्रमाणीकरण कोड", "पासकोड", "aapka otp", "apna otp",
        "otp hai", "otp darj", "वन टाइम पासवर्ड", "वन-टाइम पासवर्ड", "डिलीवरी ओटीपी", "सत्यापन पिन", "डिलीवरी पिन", "गुप्त ओटीपी", "लॉगिन ओटीपी", "लॉगिन कोड", "प्रमाणीकरण पिन", "कोड:", "कोड ", "تصدیقی کوڈ", "او ٹی پی",
        // Bengali (বাংলা)
        "যাচাইকরণ কোড", "ওয়ান-টাইম পাসওয়ার্ড", "ওয়ান টাইম পাসওয়ার্ড", "ওটিপি", "নিরাপত্তা কোড", "লগইন কোড",
        "আপনার কোড হল", "লগইন ওটিপি", "ভেরিফিকেশন কোড", "ভেরিফিকেশন পিন", "ডেলিভারি ওটিপি", "যাচাইকরণ পিন", "রাইড শুরুর পিন", "গোপন কোড",
        // Turkish (Türkçe)
        "doğrulama kodu", "dogrulama kodu", "güvenlik kodu", "guvenlik kodu",
        "onay kodu", "onay kodun", "onay kodunuz", "doğrulama kodun", "güvenlik kodun",
        "sms şifresi", "sms kodu", "giriş kodu", "tek kullanımlık kod", "mobil onay kodu", "tek kullanımlık şifre", "tek kullanimlik sifre",
        // Vietnamese (Tiếng Việt)
        "mã xác minh", "ma xac minh", "mã xác thực", "mã xác nhận",
        "mã bảo mật", "ma bao mat", "mã otp",
        // Indonesian / Malay (Bahasa)
        "kode verifikasi", "kode keamanan", "kode konfirmasi", "kata sandi sekali pakai",
        "kode rahasia", "kod rahsia", "nomor verifikasi", "kode login", "kode akses", "kod otp",
        "kode otp anda adalah", "kode keamanan anda adalah", "kod pengesahan", "kod keselamatan",
        // Marathi (मराठी)
        "तुमचा ओटीपी", "सत्यापन कोड", "सुरक्षा कोड", "लॉगिन कोड", "ओटीपी आहे", "एकवेळचा पासवर्ड",
        "डिलिव्हरी पिन", "डिलिव्हरी ओटीपी", "पडताळणी कोड", "पडताळणी ओटीपी", "प्रमाणीकरण कोड", "खाजगी कोड",
        // Telugu (తెలుగు)
        "ధృవీకరణ కోడ్", "ధ్రువీకరణ కోడ్", "రహస్య కోడ్", "వన్-టైమ్ పాస్‌వర్డ్", "మీ ఓటీపీ", "లాగిన్ కోడ్",
        "డెలివరీ పిన్", "భద్రతా కోడ్", "రహస్య ఓటీపీ", "రహస్య పిన్", "ధృవీకరణ పిన్",
        // Tamil (தமிழ்)
        "சரிபார்ப்புக் குறியீடு", "பாதுகாப்புக் குறியீடு", "ஒருமுறை கடவுச்சொல்", "உங்கள் ஓடிபி", "உள்நுழைவு குறியீடு",
        "சரிபார்ப்பு பின்", "டெலிவரி பின்", "ரகசிய குறியீடு", "உறுதிப்படுத்தல் குறியீடு",
        // Gujarati (ગુજરાતી)
        "ચકાસણી કોડ", "સુરક્ષા કોડ", "વન-ટાઇમ પાસવર્ડ", "તમારો ઓટીપી", "લોગિન કોડ",
        "વેરિફિકેશન પિન", "ડિલિવરી પિન", "સિક્રેટ કોડ", "ગુપ્ત કોડ", "પ્રમાણીકરણ કોડ"
    )

    private val proximityKeywords = listOf(
        "otp", "aotp", "code", "pin", "passcode", "código", "codigo", "clave", "schlüssel", "пароль",
        "codice", "kodu", "kodunuz", "şifre", "şifreniz", "رمز", "كود", "코드", "번호", "コード", "குறியீடு", "కోడ్", "কোড", "કોડ",
        "battle.net", "battlenet", "blizzard", "verification",
        "flipkart", "amazon", "swiggy", "zomato", "meesho", "myntra", "snapdeal", "nykaa",
        "paytm", "phonepe", "gpay", "razorpay", "juspay", "hdfc", "sbi", "icici", "axis", "kotak",
        "uber", "ola", "rapido", "zippay", "blinkit", "bigbasket", "dunzo", "netflix", "microsoft",
        "apple", "google", "shein", "github", "gitlab", "discord", "steam", "epic", "paypal",
        "binance", "coinbase", "zerodha", "groww", "upstox", "zepto", "tataneu", "irctc",
        "instagram", "facebook", "twitter", "linkedin", "snapchat", "telegram"
    )

    // Footer boundaries for deprioritization
    private val footerBoundaries = listOf(
        "terms of", "privacy policy", "unsubscribe", "this message was sent to", 
        "the team", "all rights reserved", "©", "copyright", "thanks,", "thank you,", "regards,", "sincerely,",
        "todos los derechos", "tous droits réservés", "alle rechte vorbehalten"
    )

    private val asciiGenuineCombinedRegex: Regex by lazy {
        val parts = genuineOtpKeywords
            .filter { kw -> kw.none { ch -> ch.code > 127 } }
            .sortedByDescending { it.length }
            .map { kw ->
                val escaped = Regex.escape(kw)
                val prefixBoundary = if (kw.first().isLetterOrDigit()) "\\b" else ""
                val suffixBoundary = if (kw.last().isLetterOrDigit()) "\\b" else ""
                "$prefixBoundary$escaped$suffixBoundary"
            }
        Regex("(?i)(?:${parts.joinToString("|")})")
    }

    private val nonAsciiGenuineKeywords: List<String> by lazy {
        genuineOtpKeywords.filter { kw -> kw.any { ch -> ch.code > 127 } }
    }

    private val asciiProximityCombinedRegex: Regex by lazy {
        val parts = proximityKeywords
            .filter { kw -> kw.none { ch -> ch.code > 127 } }
            .sortedByDescending { it.length }
            .map { kw -> "\\b${Regex.escape(kw)}\\b" }
        Regex("(?i)(?:${parts.joinToString("|")})")
    }

    private val nonAsciiProximityKeywords: List<String> by lazy {
        proximityKeywords.filter { kw -> kw.any { ch -> ch.code > 127 } }
    }

    private val contextWindowWords = listOf(
        "verify", "verification", "sign", "login", "auth", "confirm", "secret",
        "access", "protect", "valid", "seguridad", "verificar", "confirmer",
        "share", "code", "pin", "passcode"
    )

    // Precompiled helper regexes (compiled once, never inside hot paths)
    private val styleTagRegex = Regex("(?is)<style.*?>.*?</style>")
    private val scriptTagRegex = Regex("(?is)<script.*?>.*?</script>")
    private val blockTagRegex = Regex("(?i)</?(p|div|br|tr|ul|li|h[1-6]|td|th)[^>]*>")
    private val anyHtmlTagRegex = Regex("<[^>]*>")
    private val numericHtmlEntityRegex = Regex("&#(\\d{1,5});")
    private val hexHtmlEntityRegex = Regex("(?i)&#x([0-9a-f]{1,4});")
    private val multiSpaceRegex = Regex("[ \\t]+")
    private val multiNewlineRegex = Regex("\\n\\s*\\n")

    private val appBrandNeutralizeRegex = Regex("(?i)(?:\\botp\\s*sync(?:er)?\\b|com\\.opensourcebhaiya\\.otpsync)")
    private val uuidRegex = Regex("(?i)\\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\b")
    private val compoundHexIdRegex = Regex("(?i)\\b(?=[0-9a-z-]*[a-f][0-9a-z-]*-)[0-9a-f]{3,}(?:-[0-9a-f]{3,}){2,}\\b")
    private val isoDateRegex = Regex("\\b(?:20\\d{2}[-/]\\d{1,2}[-/]\\d{1,2}|\\d{1,2}[-/]\\d{1,2}[-/]20\\d{2})\\b")

    private val unicodeWhitespaceRegex = Regex("[\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000]")
    private val retrieverPrefixStartRegex = Regex("^(?:\\[#\\]|<#>|#)\\s*")
    private val retrieverPrefixBeforeDigitRegex = Regex("(?:\\[#\\]|<#>)\\s*(?=\\d)")
    private val retrieverHashSuffixRegex = Regex("(?<=\\s)[a-zA-Z0-9+/]{11}\\b\\s*$")
    private val verticalDigitsRegex = Regex("(?m)^(\\d)[ \\t]*\\r?\\n[ \\t]*(\\d)[ \\t]*\\r?\\n[ \\t]*(\\d)[ \\t]*\\r?\\n[ \\t]*(\\d)(?:[ \\t]*\\r?\\n[ \\t]*(\\d))?(?:[ \\t]*\\r?\\n[ \\t]*(\\d))?(?:[ \\t]*\\r?\\n[ \\t]*(\\d))?(?:[ \\t]*\\r?\\n[ \\t]*(\\d))?$")
    private val spacedSingleDigitsRegex = Regex("\\b(\\d)[ \\t]+(\\d)[ \\t]+(\\d)[ \\t]+(\\d)(?:[ \\t]+(\\d))?(?:[ \\t]+(\\d))?(?:[ \\t]+(\\d))?(?:[ \\t]+(\\d))?\\b")
    private val symbolSeparatedDigitsRegex = Regex("\\b(\\d)[ \\t]*[-·•][ \\t]*(\\d)[ \\t]*[-·•][ \\t]*(\\d)[ \\t]*[-·•][ \\t]*(\\d)(?:[ \\t]*[-·•][ \\t]*(\\d))?(?:[ \\t]*[-·•][ \\t]*(\\d))?(?:[ \\t]*[-·•][ \\t]*(\\d))?(?:[ \\t]*[-·•][ \\t]*(\\d))?\\b")
    private val chunkedDigitsRegex = Regex("\\b(\\d{2,4})[- ](\\d{2,4})(?:[- ](\\d{2,4}))?\\b")
    private val wrappedBracketsRegex = Regex("[\\[\\(【「『（［](\\d{4,8})[\\]\\)】」』）］]")
    private val invisibleCharsRegex = Regex("[\\u200B\\u200C\\u200D\\uFEFF]")
    private val leadingQuoteRegex = Regex("(?<=[^\\w]|^)[\"'\\[\\]()<>]+(?=\\d)")
    private val trailingQuoteRegex = Regex("(?<=\\d)[\"'\\[\\]()<>]+(?=[^\\w]|$)")
    private val helplineMaskRegex = Regex("(?i)\\b(?:1800|1860|1900|1901|1[- ]?800)(?:[- ]*\\d{3,7})+\\b")
    private val contactHelplineMaskRegex = Regex("(?i)\\b(contact(?:\\s+us)?(?:\\s+on|\\s+at)?|call(?:\\s+us)?(?:\\s+on|\\s+at)?|customer\\s+care(?:\\s*:)?|helpdesk(?:\\s*:)?|helpline(?:\\s*:)?|support(?:\\s*:)?|toll[- ]?free(?:\\s+(?:number|no\\.?)?)?(?:\\s*:)?|reach\\s+us(?:\\s+at)?|dial|fraud(?:\\s+activity)?(?:\\s*[,:]|\\s+please\\s+contact[:\\s]*))[ \\t]*[:=]?[ \\t]*(?:(?:number|no\\.?)\\s*[:=]?\\s*)?(?:\\+?\\d{1,4}[- ]+){0,3}\\+?\\d{3,14}\\b")

    private val explicitOtpPrefixRegex = Regex("(?i)(?:otp|code|pin|passcode|código|clave|код|ओटीपी|पिन)\\s*(?:is|:|=|-|है)?\\s*$")
    private val maskedCardRegex = Regex("(?:ending(?:\\s+in|\\s+with)?|terminada\\s+en|terminata\\s+con|finissant\\s+par|endend\\s+auf|card|tarjeta|carte|karte|a/c|ac|account|cuenta|compte|konto|kart|المنتهي(?:\\s+برقم)?|खाता|कार्ड)\\s*[:#]?\\s*[*xX]*\\s*$")
    private val repeatedMaskRegex = Regex("[*xX]{2,}\\s*$")
    private val currencyPrefixRegex = Regex("(?:rs\\.?|inr|usd|eur|gbp|cad|aud|sgd|brl|rub|jpy|cny|amount|amt|importe|monto|montant|betrag|importo|сумма|金额|金額|tutar|jumlah|مبلغ|ر\\.س|रु|र)\\s*[:=]?\\s*$")
    private val currencySuffixRegex = Regex("^\\s*(?:rs|inr|usd|eur|gbp|cad|aud|rub|元|ر\\.س)")
    private val referencePrefixRegex = Regex("(?:ref(?:erence|erencia|érence)?|riferimento|order|pedido|commande|bestellung|ordine|operaci[oó]n|vorgang|transacci[oó]n|transazione|transaction|operazione|заказ(?:\\s*№)?|номер\\s+заказа|订单(?:号)?|注文(?:番号)?|주문(?:번호)?|참조(?:번호)?|sipariş|مرجع|رقم\\s+(?:المرجع|الطلب)|संदर्भ|ऑर्डर|अर्डर|অর্ডার|রেফারেন্স|ఆర్డర్|రిఫరెన్స్|ஆர்டர்|குறிப்பு(?:\\s*எண்)?|ઓર્ડર|સંદર્ભ|txn|ticket|case|awb|tracking|单号|快递单号|invoice|factura|rechnung|statement|beneficiary|destinatario|empfänger|bénéficiaire|store|tienda|magasin|arn|srn|urn|pran|uan|crn|cif|pan|tan|din|cin|gstin|pnr|ack|reg[- ]?\\d*|form[- ]?\\d*|acknowledg(?:e)?ment|application|registration|challan|complaint|notice|circular|appeal|assessment|(?:global\\s+)?rating|certificate|developer|merchant|policy|package|version\\s*code|build|support|client|session|request|correlation|trace|product|docket|irn|eway)\\s*(?:(?:no\\.?|num(?:ber)?|id|#|№|:|-|=)\\s*(?:[a-z]{1,4}[- ]?)?|\\s)\\s*$")
    private val pincodePrefixRegex = Regex("(?:pin(?:\\s*code)?|postal(?:\\s*code)?|zip(?:\\s*code)?|código\\s*postal|code\\s*postal|plz)\\s*[:=]?\\s*$")
    private val usIntlPhoneRegex = Regex("(?:\\+?\\d{1,3}[- ]?)?\\(?\\d{3}\\)?[- ]\\d{3}[- ]\\d{4}")
    private val groupedPhoneRegex = Regex("\\d{3,4}[- ]+\\d{3,4}[- ]+\\d{3,4}")
    private val helplineKeywordRegex = Regex("(?:\\b(?:call(?:\\s+us)?|helpline|contact(?:\\s+us)?|dial|toll[- ]?free|customer\\s+care|helpdesk|fraud|reach\\s+us|kundenservice|servizio\\s+clienti|mobile|tel|whatsapp\\s+no)\\b|\\bphone\\s*[:=]|संपर्क)")
    private val explicitOtpBefore7PlusRegex = Regex("(?i)(?:\\ba?otp|verification\\s+code|security\\s+code|login\\s+code|sign[- ]in\\s+code|auth\\s+code|passcode|código|clave|passwort|код|ओटीपी|पासवर्ड)[^.!\\n\\r]{0,60}?(?:is|:|=|है)?\\s*$")
    private val tollFreeWindowRegex = Regex("(?:1800|1860|1600|1900|1[- ]?800|\\+?\\d{1,3})[- ]+\\d{2,4}[- ]+\\d{3,4}")
    private val slashPhoneRegex = Regex("\\d{4,11}\\s*/\\s*\\d{4,11}")
    private val pendingOtpInReceiptRegex = Regex("(?i)\\b(?:use|enter)?\\s*(?:an?\\s+)?otp\\s*[:=]?\\s*\\d{4,8}\\b")
    private val pendingOtpInNoticeRegex = Regex("(?i)(?:(?:\\buse|\\benter|\\bverify\\s+with)\\s+(?:an?\\s+)?(?:otp|verification\\s+code|security\\s+code|passcode)|\\b(?:verification\\s+code|security\\s+code|one[- ]time\\s+password|passcode)\\s*(?:is|:|=)\\s*[0-9A-Za-z]{4,8}|\\b(?:your|the)\\s+otp\\s+(?:is|:|=)\\s*\\d{4,8})")
    private val dateTimestampFileRegex = Regex("202[0-9][-_.]?(?:0[1-9]|1[0-2])[-_.]?(?:0[1-9]|[12][0-9]|3[01])[-_.]?(\\d{6})\\b")
    private val webOtpSuffixRegex = Regex("(?iu)@[\\p{L}\\p{M}\\p{Nd}\\p{Cf}.-]+\\s+#$")
    private val hashtagPrefixRegex = Regex("#[A-Za-z0-9_-]*$")

    private val disclaimerStripRegex1 = Regex("(?i)(?:safe\\s+banking\\s+tip|security\\s+tip|safety\\s+tip|security\\s+advice|important\\s+notice|caution|disclaimer|warning|aviso\\s+de\\s+seguridad|waspada\\s+penipuan)[^.\\n\\r]*(?:never\\s+share|do\\s+not\\s+share|don'?t\\s+share|never\\s+disclose|never\\s+ask|never\\s+call|ne\\s+partagez\\s+pas|no\\s+comparta|jamás\\s+comparta|teilen\\s+sie\\s+nicht|geben\\s+sie\\s+niemals|nunca\\s+le\\s+solicitará|tidak\\s+pernah\\s+meminta|कभी\\s+भी\\s+शेयर\\s+न\\s+करें|साझा\\s+न\\s+करें)[^.\\n\\r]*[.!]?")
    private val disclaimerStripRegex2 = Regex("(?i)\\b(?:bank\\s+(?:never|will\\s+never)\\s+asks?\\s+for|we\\s+never\\s+ask\\s+for|never\\s+share\\s+your\\s+(?:internet\\s+banking|credentials|bank\\s+details|password|pin|mpin|cvv|otp))[^.\\n\\r]*[.!]?")
    private val couponStripRegex = Regex("(?i)\\b(?:coupon|promo|discount|voucher|referral)\\s+code\\b")
    private val numberCandidateRegex = Regex("(?<![0-9A-Za-z])([0-9]{4,10}|[A-Z0-9]{4,10})(?![0-9A-Za-z])")

    private val expiryAbsolutePattern = Regex("(?iu)(?:expires?\\s+at|valid\\s+(?:till|until)|expira\\s+a\\s+las|valable\\s+jusqu['’]à|gültig\\s+bis|válido\\s+até|valido\\s+fino\\s+alle)\\s+(\\d{1,2}):(\\d{2})(?:\\s*(AM|PM|am|pm))?")
    private val expiryUnitRegexStr = "(seconds?|secs?|s|minutes?|mins?|m|hours?|hrs?|h|segundos?|secondes?|sekunden?|sek|secondi|секунд[уыа]?|сек|秒(?:钟|鐘)?|초|ثوانٍ?|ثانية|saniye|detik|सेकंड|सेकंद|সেকেন্ড(?:ের)?|సెకన్లు|సెకను|వినిమిషం|வினாடிகள்|விநாடிகள்|સેકંડ|સેકન્ડ|minutos?|minuti|minuten?|минуты?|минут[уы]?|мин|분|分(?:钟|鐘|間)?|دقائق|دقيقة|dakika|dk|menit|मिनट|मिनिटां?(?:साठी|पर्यंत)?|मिनिटे?|মিনিট(?:ের)?|నిమిషాలు|నిమిషాల|నిమిషం|நிமிடங்கள்|நிமிடங்களுக்கு|நிமிடம்|મિનિટ|horas?|heures?|stunden?|std|ore|часа?|часов|ч|시간|時間|小时|小時|ساعات|ساعة|saat|jam|घंटे?|तास|ঘণ্টা(?:র)?|ঘন্টা(?:র)?|గంటలు|గంట|மணி|કલાક)(?![a-zA-Z\\p{L}])"
    private val expiryRelativePatterns = listOf(
        // English & universal numeric-before-unit patterns
        Regex("(?iu)expir(?:es?|ed|ing)\\s+(?:in|within|after)\\s+(\\d+)\\s*$expiryUnitRegexStr"),
        Regex("(?iu)valid\\s+(?:for|up\\s+to)\\s+(\\d+)\\s*$expiryUnitRegexStr"),
        Regex("(?iu)(?:use|enter|verify|redeem|complete)\\s+(?:it\\s+|this\\s+code\\s+)?within\\s+(?:next\\s+)?(\\d+)\\s*$expiryUnitRegexStr"),
        Regex("(?iu)(?:otp|code|pin|passcode)\\s+(?:is\\s+)?valid\\s+(?:for\\s+)?(\\d+)\\s*$expiryUnitRegexStr"),
        Regex("(?iu)(\\d+)[- ]*$expiryUnitRegexStr\\s+(?:otp|code|pin|password|validity)"),
        Regex("(?iu)(?:this\\s+)?(?:code|otp|pin|passcode|password)\\s+(?:will\\s+)?(?:expire|expir)\\s+(?:in|after)\\s+(\\d+)\\s*$expiryUnitRegexStr"),
        // Spanish / Portuguese / Italian / French / German / Indonesian / Turkish / Russian
        Regex("(?iu)(?:v[aá]lid[oa](?:\\s+(?:por|durante|para|per))?|validit[àa]|expira\\s+(?:em|en)|caduca\\s+en|valable(?:\\s+pendant)?|expire\\s+dans|gültig(?:\\s+(?:für|fuer))?|läuft\\s+ab\\s+in|berlaku(?:\\s+(?:selama|untuk))?|geçerlilik(?:\\s+süresi)?|geçerlidir|действителен(?:\\s+в\\s+течение)?|истекает\\s+через)\\s+(\\d+)\\s*$expiryUnitRegexStr"),
        Regex("(?iu)(\\d+)\\s*$expiryUnitRegexStr\\s+(?:içinde\\s+geçerlidir|geçerlidir|geçerli|berlaku|valable|gültig|valido|válido|válida)"),
        // Hindi / Marathi / Bengali / Telugu / Tamil / Gujarati
        Regex("(?iu)(\\d+)\\s*$expiryUnitRegexStr\\s*(?:के\\s+लिए|तक|में|बाद|पर्यंत|साठी|मध्ये|জন্য|এর\\s+জন্য|মধ্যে|లోపు|వరకు|కు|க்கு|உள்|માં|માટે|સુધી)?\\s*(?:वैध|मान्य|समाप्त|एक्सपायर|वैधता|वैध\\s+आहे|বৈধ|মেয়াদ|చెల్లుబాటు|செல்லுபடியாகும்|માન્ય)"),
        Regex("(?iu)(?:केवल|अगले|फक्त|ಮಾತ್ರ|మరో|அடுத்த|માત્ર)\\s*(\\d+)\\s*$expiryUnitRegexStr"),
        // Chinese / Japanese / Korean
        Regex("(?iu)(\\d+)\\s*(分钟内|分鐘內|分钟|分鐘|秒钟内|秒钟|秒|小时|小時|分間|分以内|分|秒間|時間|분간|분\\s*이내|분\\s*동안|분|초\\s*이내|초|시간)\\s*(?:内|以内|이내|간|동안|有效|有効|유효)?"),
        // Arabic
        Regex("(?iu)(?:صالح(?:ة)?(?:\\s+(?:لمدة|لـ))?|ينتهي\\s+خلال|خلال)\\s+(\\d+)\\s*$expiryUnitRegexStr"),
        // Unambiguous non-ASCII standalone duration phrases inside confirmed OTP messages
        Regex("(?iu)(\\d+)\\s*(সেকেন্ড(?:ের)?(?:\\s*মধ্যে)?|సెకన్లు|సెకను|వినిమిషం|வினாடிகள்|விநாடிகள்|સેકંડ|સેકન્ડ|मिनिटां?(?:साठी|पर्यंत)?|मिनिटे?|মিনিট(?:ের)?|నిమిషాలు|నిమిషాల|నిమిషం|நிமிடங்கள்|நிமிடங்களுக்கு|நிமிடம்|મિનિટ(?:માં)?)(?=\\s|\\.|,|।|$)"),
        Regex("(?iu)(\\d+)\\s*$expiryUnitRegexStr\\s*(?:లోపు|వరకు|க்கு|உள்|মধ্যে|ের\\s+মধ্যে|માં|માં\\s+સમાપ્ત)")
    )
    private val expiryArabicDualMinuteRegex = Regex("(?:صالح(?:ة)?\\s+لمدة|خلال)\\s+(دقيقتين|دقيقتان)")
    private val expiryArabicDualHourRegex = Regex("(?:صالح(?:ة)?\\s+لمدة|خلال)\\s+(ساعتين|ساعتان)")

    // ══════════════════════════════════════════════════════════════════════════════
    // PHASE 1: HIGH-CONFIDENCE ANCHOR MATCHING PATTERNS (Precompiled, ReDoS-safe)
    // ══════════════════════════════════════════════════════════════════════════════
    private val anchorPatterns = listOf(
        // 1. W3C WebOTP Standard format: "@example.com #123456" or "@domain.io #A3F92"
        Regex("(?iu)@[\\p{L}\\p{M}\\p{Nd}\\p{Cf}.-]+\\s+#([0-9A-Za-z]{4,10})\\b"),

        // 2. Google and platform prefixes: "G-123456", "FB-12345", "TW-123456", "WL-123456" (never preceded by #)
        Regex("(?i)(?<![#@\\w])(?:G|C|B|V|FB|TW|WL|GH|MS|VK|TG)[- ]([0-9]{4,8})\\b"),

        // 2b. Notification quick-action copy buttons: "Copy 888618", "Copy OTP: 888618", "Copy code 888618", "Copier le code 888618", "Copiar código 888618"
        Regex("(?i)\\b(?:copy|copier|copiar|kopieren)\\s*(?:le\\s+code|el\\s+c[oó]digo|otp|code|pin|código|codigo|clave|код)?\\s*[:=–\\-#]?\\s*([0-9A-Za-z]{4,10})\\b"),

        // 3. Steam Guard specifically: 5 uppercase letters/digits
        Regex("(?i)\\b(?:steam\\s+guard(?:\\s+(?:code|код|코드|コード|કોડ))?)\\s*(?:is|:|：|=|\u2013|-|\\s)\\s*([0-9A-Z]{5})\\b"),

        // 4. Universal platform/service + OTP/code: "WhatsApp kodunuz: 829104", "Steam Guard 코드: 4LM7P", "Battle.net code: N2F6T6"
        // Uses (?<![\p{L}\p{Nd}]) instead of \b so non-ASCII service names (e.g. টেলিগ্রাম) match cleanly.
        // Never allow non-numeric word-skip to eat the leading letter of an alphanumeric token containing digits (e.g. N2F6T6).
        Regex("(?iu)(?<![\\p{L}\\p{Nd}])(?:whatsapp|telegram|uber|rapido|netflix|apple|google|microsoft|steam\\s*guard|battle\\.?net|blizzard|playstation|nintendo|riot|twitch|roblox|valve|stripe|coinbase|github|discord|dana|korail|turkcell|vodafone|blutv|novo\\s*banco|t-bank|т-банк|тинькофф|ozon|spotify|zomato|swiggy|flipkart|amazon|meesho|tata\\s*neu|irctc|당근|코레일|ডিজிட்டল|ડિજિટલ|дигитал|টেলিগ্রাম|ടെலிகிராம்|టెలిగ్రామ్)\\s+(?:[\\p{L}'-]+\\s+){0,5}(?:code|otp|pin|passcode|verification|kod(?:u|unuz)?|şifre(?:niz)?|codice|código|codigo|clave|senha|رمز|كود|код|пароль|कोड|কোড|కోడ్|குறியீடு|코드|コード|કોડ|પિન|વાપરો|ఉపయోగించండి|பயன்படுத்தவும்)(?:[ \\t]+(?!(?=[0-9A-Za-z]{4,10}(?![0-9A-Za-z]))[0-9A-Za-z]*\\d)[\\p{L}\\p{M}\\p{Pd}'.,-]{1,15}){0,2}(?:[ \\t]*[:=–\\-#।][ \\t]*|[ \\t]+|[ \\t]*\\r?\\n[ \\t]*)([0-9A-Za-z]{4,10})(?![0-9A-Za-z])"),

        // 4b. Universal code keyword + platform: "Kode WhatsApp: 829104", "Код WhatsApp: 829-104", "টেলিগ্রাম কোড: 49201"
        Regex("(?iu)(?<![\\p{L}\\p{Nd}])(?:code|otp|pin|passcode|kod(?:u|unuz)?|kode|şifre(?:niz)?|codice|código|codigo|clave|senha|mot\\s+de\\s+passe|رمز|كود|[Кк]од|[Пп]ароль|код|пароль|কোড|కోడ్|குறியீடு|코드|コード|કોડ)\\s+(?:(?:de|do|da|di|für|d'|para|для|for)\\s+(?:[\\p{L}]+\\s+)?){0,2}(?:whatsapp|telegram|uber|rapido|netflix|apple|google|microsoft|steam|battle\\.?net|blizzard|discord|github|dana|spotify|zomato|swiggy|flipkart|amazon|ozon|টেলিগ্রাম|ടെலிகிராம்|టెలిగ్రామ్)(?:[ \\t]+(?!(?=[0-9A-Za-z]{4,10}(?![0-9A-Za-z]))[0-9A-Za-z]*\\d)[\\p{L}\\p{M}\\p{Pd}'.,-]{1,15}){0,2}(?:[ \\t]*[:=–\\-#।][ \\t]*|[ \\t]+|[ \\t]*\\r?\\n[ \\t]*)([0-9A-Za-z]{4,10})(?![0-9A-Za-z])"),

        // 4c. Digits followed by use/action in Indian & Asian & Turkish languages
        Regex("(?i)(?<![\\p{L}\\p{Nd}])([0-9A-Za-z]{4,10})(?:\\s+[^\\d\\s\\n\\r]{1,15}){0,3}\\s+(?:பயன்படுத்தவும்|ఉపయోగించండి|વાપરો|વાપરા|ব্যবহার\\s+করুন|사용하세요|kodunu\\s+kullan(?:ın)?|kodunu\\s+kuryeye)(?![\\p{L}\\p{Nd}])"),

        // 4d. Direct action verbs (multilingual): "Utilisez 918204 pour...", "Gunakan 918204 untuk...", "Используйте 618294 для..."
        Regex("(?i)(?<![\\p{L}\\p{Nd}])(?:use|enter|input|utilisez|utilice|utilize|ingrese|entrez|geben\\s+sie|verwenden\\s+sie|use\\s+el|usa|gunakan|используйте|[Ии]спользуйте)\\s+(?:(?:le\\s+code(?:\\s+de\\s+\\w+)?|el\\s+c[oó]digo(?:\\s+de\\s+\\w+)?|a\\s+senha(?:\\s+de\\s+\\w+)?|код(?:\\s+проверки)?|[Кк]од(?:\\s+проверки)?|c[oó]digo\\s+de\\s+valida[cç][aã]o)\\s+)?([0-9A-Za-z]{4,10})\\s+(?:as|to|for|para|pour|um|zu|on|untuk|sich|в|входа|войти|для)(?![\\p{L}\\p{Nd}])"),
        Regex("(?i)(?<![\\p{L}\\p{Nd}])(?:use|enter|input|utilisez|utilice|utilize|ingrese|entrez|geben\\s+sie|verwenden\\s+sie|use\\s+el|usa|gunakan|используйте|[Ии]спользуйте)\\s+(?:(?:le\\s+code(?:\\s+de\\s+\\w+)?|el\\s+c[oó]digo(?:\\s+de\\s+\\w+)?|a\\s+senha(?:\\s+de\\s+\\w+)?|код(?:\\s+проверки)?|[Кк]од(?:\\s+проверки)?|c[oó]digo\\s+de\\s+valida[cç][aã]o)\\s+)?([0-9A-Za-z]{4,10})(?![0-9A-Za-z])"),

        // 4e. Direct action/use phrasing without 'to/for': "one-time password 7918", "One Time Password (OTP) 859878"
        Regex("(?i)\\b(?:one[- ]time\\s*(?:password|passcode|code)|verification\\s*(?:code|otp|pin)|security\\s*(?:code|otp|pin)|login\\s*(?:code|otp|pin)|access\\s*(?:code|otp|pin)|auth\\s*(?:code|otp|pin)|a?otp|passcode|pin|chave\\s+de\\s+segurança|clave\\s+de\\s+seguridad|código\\s+de\\s+seguridad|código\\s+de\\s+segurança|senha\\s+de\\s+uso\\s+único|contraseña\\s+de\\s+un\\s+solo\\s+uso|kata\\s+sandi\\s+sekali\\s+pakai)(?:\\s*\\([a-zA-Z0-9 ]{1,20}\\))?(?:\\s+(?:is|of|as|to|é|es|est))?[ \\t:=–\\-#]{1,4}([0-9A-Za-z]{4,10})\\b"),

        // 5. Reverse phrasing: "4829 is your Uber code", "256587 is your LOGIN OTP for Flipkart"
        Regex("(?i)\\b([0-9A-Za-z]{4,10})\\s+(?:is|es|est|é|è|lautet|hai|adalah)\\s+(?:(?:your|su|votre|dein|il\\s+tuo|la\\s+tua|il|la|aapka|apka|the|an?|kode)\\s+)?(?:[A-Za-z0-9_-]{1,20}\\s+){0,4}(?:otp|code|pin|passcode|one[- ]time\\s*(?:password|passcode|code)|verification\\s*(?:code|otp|pin)|security\\s*(?:code|otp|pin)|login\\s*(?:code|otp|pin)|access\\s*(?:code|otp|pin)|auth(?:entication|orization|orizzazione)?\\s*(?:code|otp|pin)|confirmation\\s*(?:code|pin)|autorizzazione|kode|verifikasi)\\b"),

        // 5b. Simpler reverse: "256587 is your OTP" / "123456 is the OTP" / "4829 is your Uber code"
        Regex("(?i)\\b([0-9A-Za-z]{4,10})\\s+is\\s+(?:(?:your|the|an?)\\s+)?(?:[A-Za-z0-9_-]{1,20}\\s+)?(?:a?otp|one[- ]time(?:\\s+password|\\s+code)?|verification(?:\\s+code)?|security(?:\\s+code)?|login(?:\\s+otp)?|access(?:\\s+code)?|code|password|passcode|pin)\\b"),

        // 6. Multi-line isolated code on its own line after a label, "Account Verification", or "security code:" (bounded, ReDoS-safe)
        Regex("(?im)(?:account\\s+verification|verification\\s+(?:code|pin)|security\\s+(?:code|pin)|one[- ]time\\s+(?:password|code)|your\\s+(?:security\\s+|verification\\s+)?code|código|code|passcode)[^\\n\\r]{0,120}[ \\t]*(?:\\r?\\n[ \\t]*){1,3}([0-9A-Z]{4,10})(?=[ \\t.,!?;:)]*(?:\\r?\\n|$))"),

        // 7. Bank SMS, GST & service template with context before "is/are/:" (allows inline abbreviations like "Rs." / "No." / "domain.com" without stopping early)
        Regex("(?i)\\b(?:one[- ]time\\s+(?:password|passcode|code|pin)|verification\\s+(?:code|pin|token|otp)|security\\s+(?:code|pin|token|otp)|auth(?:entication|orization)?\\s+(?:code|pin|token|otp)|confirm(?:ation)?\\s+(?:code|pin|token|otp)|login\\s+(?:code|pin|token|otp)|sign[- ]in\\s+(?:code|pin|token|otp)|access\\s+(?:code|pin|token|otp)|delivery\\s+otp|pickup\\s+otp|secret\\s+(?:code|pin)|passcode|a?otp|[A-Za-z0-9-]{2,20}\\s+(?:otp|code)|pin)(?:\\.(?![ \\t]+[A-Z])|[^.!\\n\\r:=]){0,85}(?<!\\d)(?:is|are|es|est|lautet|é|è|:|=)(?!\\d)[ \\t:=]{0,4}(?:\\r?\\n[ \\t]*)?([0-9A-Za-z]{4,10})\\b"),

        // 7b. Universal service/brand OTP template: "Your OTP for Internet Lifestyle Hub / Rs. 2499 is 123456"
        Regex("(?i)\\b(?:a?otp|code|pin|passcode|verification\\s+code)\\s+(?:for|to)\\s+(?:\\.(?![ \\t]+[A-Z])|[^.!,:\\n\\r]){1,100}?(?:\\s+is[ \\t:=]{0,3}|[ \\t]*[:=])[ \\t]*([0-9A-Za-z]{4,10})\\b"),

        // 8. Direct keyword + colon/dash/is + OTP (allows optional newline after ':'): "Telegram code: 49201", "security code:\nL65XL2"
        Regex("(?i)(?:^|[^\\p{L}\\p{Nd}])(?:code|otp|pin|passcode|[Кк]од|[Пп]ароль|رمز|کد|कोड)(?:\\s+is)?[ \\t]*[:=]{1,2}[ \\t]*(?:\\r?\\n[ \\t]*)?([0-9A-Za-z]{4,10})\\b"),

        // 9. English assignment (allows optional newline after delimiter): "Your OTP is 482913", "Here's your security code:\nL65XL2"
        Regex("(?i)\\b(?:one[- ]time\\s+(?:password|code)|verification\\s+code|security\\s+code|login\\s+code|sign[- ]in\\s+code|access\\s+code|auth(?:entication)?\\s+code|confirmation\\s+code|secret\\s+code|single[- ]use\\s+code|passcode|a?otp|pin(?:\\s+code)?)[ \\t]*(?:is|:|\u2013|-|=|#)[ \\t]*(?:\\r?\\n[ \\t]*)?([0-9A-Za-z]{4,10})\\b"),

        // 10. Hindi & Hinglish (forward & reverse)
        Regex("(?i)(?:otp|ओटीपी|सत्यापन\\s+कोड|सुरक्षा\\s+कोड|गुप्त\\s+कोड|लॉगिन\\s+कोड|वेरिफिकेशन\\s+कोड|वन[- ]?टाइम\\s+पासवर्ड|डिलीवरी\\s+ओटीपी|सत्यापन\\s+पिन|डिलीवरी\\s+पिन|गुप्त\\s+ओटीपी|प्रमाणीकरण\\s+कोड|पिन)[ \\t]*(?:hai|है|:|=|-)?[ \\t]*([0-9A-Za-z]{4,10})\\b"),
        Regex("(?iu)(?<![0-9A-Za-z])([0-9A-Za-z]{4,10})\\s+(?:आपका|तुम्हारा|अपना|aapka|apka)?\\s*(?:लॉगिन\\s+|सत्यापन\\s+|सुरक्षा\\s+|डिलीवरी\\s+)?(?:ओटीपी|कोड|पिन|otp)\\s+(?:है|hai)(?![0-9A-Za-z])"),

        // 11. Bengali assignment & reverse (allows optional parenthetical info before হল/:)
        Regex("(?i)(?:যাচাইকরণ\\s+কোড|নিশ্চিতকরণ\\s+কোড|সুরক্ষা\\s+কোড|লগইন\\s+ওটিপি|লগইন\\s+কোড|ভেরিফিকেশন\\s+কোড|ওটিপি|নিরাপত্তা\\s+কোড|ভেরিফিকেশন\\s+পিন|লগইন\\s+পিন|ডেলিভারি\\s+ওটিপি|যাচাইকরণ\\s+পিন|ওয়ান[- ]?টাইম\\s+পাসওয়ার্ড|রাইড\\s+শুরুর\\s+পিন)(?:\\s*\\([^()\\n\\r]{1,65}\\))?[ \\t]*(?:হল|হলো|:|—|-|=|\u0964){1,2}[ \\t]*([0-9A-Za-z]{4,10})\\b"),
        Regex("(?i)(?:যাচাইকরণ\\s+কোড|নিশ্চিতকরণ\\s+কোড|সুরক্ষা\\s+কোড|লগইন\\s+ওটিপি|লগইন\\s+কোড|ভেরিফিকেশন\\s+কোড|ওটিপি|নিরাপত্তা\\s+কোড|ভেরিফিকেশন\\s+পিন|লগইন\\s+পিন|ডেলিভারি\\s+ওটিপি|যাচাইকরণ\\s+পিন|ওয়ান[- ]?টাইম\\s+পাসওয়ার্ড|রাইড\\s+শুরুর\\s+পিন)[ \\t]+([0-9A-Za-z]{4,10})\\b"),
        Regex("(?i)(?<![\\p{L}\\p{Nd}])([0-9A-Za-z]{4,10})\\s+(?:আপনার\\s+)?(?:(?:সুরক্ষা|যাচাইকরণ|ভেরিফিকেশন|লগইন|নিরাপত্তা)\\s+)?(?:কোড|ওটিপি)(?![\\p{L}\\p{Nd}])"),

        // 12. Spanish (forward & reverse)
        Regex("(?i)\\b(?:código|codigo|clave)\\s+(?:única|unica|dinámica|dinamica|de\\s+(?:verificación|verificacion|seguridad|confirmación|confirmacion|acceso|entrega|recogida|firma))\\s*(?:es\\s*:?|:|=|\u2013|-|#)?\\s*([0-9A-Za-z]{4,10})\\b"),
        Regex("(?i)\\b(?:código|codigo|clave)\\s*(?:es\\s*:?|:|=|\u2013|-|#)\\s*([0-9A-Za-z]{4,10})\\b"),

        // 13. French (forward & reverse)
        Regex("(?i)\\b(?:code\\s+d'(?:autorisation|accès|activation)|code\\s+de\\s+(?:confirmation|vérification|sécurité|validation|retrait|livraison)|mot\\s+de\\s+passe(?:\\s+(?:à\\s+usage\\s+unique|temporaire))?)\\s*(?:est(?:\\s+le)?\\s*:?|:|=|-|#)\\s*([0-9A-Za-z]{4,10})\\b"),
        Regex("(?i)\\b([0-9A-Za-z]{4,10})\\s+est\\s+(?:votre|le)\\s+code(?:\\s+de\\s+(?:vérification|sécurité|confirmation|validation))?\\b"),

        // 14. German (forward & reverse)
        Regex("(?i)\\b(?:(?:freigabe|sicherheits|bestätigungs|verifizierungs|aktivierungs|abhol|liefer|buchungs|autorisierungs)?code|einmalpasswort|einmalkennwort|einmalcode|sms-?tan|mobiletan|pushtan|tan)[^.!\\n\\r:=#-]{0,35}(?:lautet|ist|:|=|-|#)[ \\t:=]{0,3}([0-9A-Za-z]{4,10})\\b"),
        Regex("(?i)\\blautet\\s+(?:ihr\\s+)?(?:sicherheits|bestätigungs|verifizierungs|freigabe)?(?:code|einmalpasswort|passwort|tan|smstan)[ \\t:=—–-]{1,3}([0-9A-Za-z]{4,10})\\b"),
        Regex("(?i)\\b([0-9A-Za-z]{4,10})\\s+(?:ist|lautet)\\s+(?:ihr|dein)\\s+(?:sicherheits|bestätigungs|verifizierungs|einmal)?(?:code|passwort|tan)\\b"),

        // 15. Portuguese (forward & reverse)
        Regex("(?i)\\b(?:código|codigo|chave)\\s+(?:de\\s+(?:verificação|verificacao|segurança|seguranca|confirmação|confirmacao|acesso|validação|validacao|entrega|levantamento|recolha))\\s*(?:é\\s*:?|e|:|=|-|#)?\\s*([0-9A-Za-z]{4,10})\\b"),
        Regex("(?i)\\b(?:código|codigo|chave)\\s*(?:é\\s*:?|:|=|-|#)\\s*([0-9A-Za-z]{4,10})\\b"),
        Regex("(?i)\\b([0-9A-Za-z]{4,10})\\s+é\\s+(?:o\\s+seu|seu)\\s+(?:código|codigo)(?:\\s+de\\s+(?:verificação|segurança))?\\b"),

        // 16. Italian (forward & reverse)
        Regex("(?i)\\b(?:codice\\s+di\\s+(?:verifica|sicurezza|conferma|autorizzazione|accesso|consegna|ritiro)|codice\\s+dispositivo|codice\\s+sms|codice\\s+usa\\s+e\\s+getta|codice\\s+otp)\\s*(?:è\\s*:?|e|:|=|-|#)\\s*([0-9A-Za-z]{4,10})\\b"),
        Regex("(?i)\\b([0-9A-Za-z]{4,10})\\s+è\\s+il\\s+(?:tuo|suo)\\s+codice(?:\\s+di\\s+(?:verifica|sicurezza))?\\b"),

        // 17. Russian (forward & reverse)
        Regex("(?i)[Кк]од\\s+([0-9A-Za-z]{4,10})\\s+для\\s+подтверждения(?![\\p{L}\\p{Nd}])"),
        Regex("(?i)[Кк]од\\s+(?:для\\s+получения|выдачи)[^0-9\\n\\r]{0,30}\\s+([0-9A-Za-z]{4,10})\\b"),
        Regex("(?i)[Кк]од\\s+получения\\s+заказа[^:\\n\\r]{0,40}:\\s*([0-9]{4,10})\\b"),
        Regex("(?i)(?:заказа|посылки)[^0-9:\\n\\r]{0,40}:\\s*([0-9A-Za-z]{4,10})\\b"),
        Regex("(?i)(?:[Кк]од|[Сс][Мм][Сс]-?[Кк]од|[Пп]роверочный\\s+[Кк]од|[Оо]дноразовый\\s+(?:[Пп]ароль|[Кк]од)|[Кк]од\\s+(?:подтверждения(?:\\s+операции)?|безопасности|авторизации|для\\s+входа|для\\s+подтверждения|получения|выдачи|доступа))[ \\t]*(?:[:=—–-]|это|для\\s+подтверждения)?[ \\t]*([0-9A-Za-z]{4,10})\\b"),
        Regex("(?i)(?:[Вв]аш\\s+(?:[Пп]роверочный\\s+|[Оо]дноразовый\\s+)?(?:[Кк]од|[Пп]ароль))\\s*[:=—–-]?\\s*([0-9A-Za-z]{4,10})\\b"),
        Regex("(?i)\\b([0-9A-Za-z]{4,10})\\s*[—–-]?\\s*(?:это\\s+)?ваш\\s+(?:проверочный\\s+|одноразовый\\s+)?(?:код|пароль)\\b"),

        // 18. Chinese (forward & reverse)
        Regex("(?i)(?:动态验证码|动态密码|动态口令|登录验证码|短信验证码|验证码|驗證碼|确认码|確認碼|安全码|安全碼|动态码|取件码|提货码|取件验证码|身份验证码|核验验证码)[为是：:= \\t]{0,4}([0-9A-Za-z]{4,10})(?![0-9A-Za-z])"),
        Regex("(?i)(?<![0-9A-Za-z])([0-9A-Za-z]{4,10})\\s*(?:为|是)\\s*(?:您的)?(?:动态验证码|动态密码|验证码|驗證碼|安全码)(?![0-9A-Za-z])"),

        // 19. Japanese (forward & reverse, allows optional parenthetical info before は/:)
        Regex("(?i)(?:セキュリティ認証コード|ログイン認証コード|認証コード|確認コード|セキュリティコード|ワンタイムパスワード|ガードコード|Steam\\s*ガードコード|認証番号|確認番号|配達コード|本人確認コード|暗証番号)(?:\\s*[（(][^()（）\\n\\r]{1,65}[）)])?[ \\t]*(?:は|：|:|=)[ \\t]*([0-9A-Za-z]{4,10})(?![0-9A-Za-z])"),
        Regex("(?i)(?:セキュリティ認証コード|ログイン認証コード|認証コード|確認コード|セキュリティコード|ワンタイムパスワード|ガードコード|Steam\\s*ガードコード|認証番号|確認番号|配達コード|本人確認コード|暗証番号)[は：:= \\t]{0,4}([0-9A-Za-z]{4,10})(?![0-9A-Za-z])"),
        Regex("(?i)(?<![0-9A-Za-z])([0-9A-Za-z]{4,10})\\s*(?:が|は|を)(?:[^\\d\\s\\n\\r]{1,20}\\s*)?(?:セキュリティ認証コード|認証コード|確認コード|セキュリティコード|ワンタイムパスワード|認証番号|本人確認コード|暗証番号)(?![0-9A-Za-z])"),

        // 20. Korean (forward & reverse)
        Regex("(?iu)(?:\\[?\\s*(?:(?:본인|휴대폰|로그인)?인증\\s*번호(?:는)?|확인\\s*번호(?:는)?|확인\\s*코드(?:는)?|로그인\\s*인증\\s*코드(?:는)?|보안\\s*(?:확인\\s*)?코드(?:로|는)?|인증\\s*코드(?:는)?|승인\\s*번호|일회용\\s*비밀번호|일회용\\s*인증번호|SMS\\s*인증번호)\\s*\\]?)(?:\\s+[^0-9\\s\\n\\r]{1,12}){0,2}[ \\t:=—–-]{0,3}\\[?([0-9A-Za-z]{4,10})\\]?(?![0-9A-Za-z])"),
        Regex("(?iu)(?<![0-9A-Za-z])([0-9A-Za-z]{4,10})\\s*(?:이|가)\\s*(?:인증번호|인증코드|보안코드)(?![0-9A-Za-z])"),

        // 21. Arabic (forward & reverse)
        Regex("(?i)(?:رمز|كود)[^0-9:\\n\\r—=-]{0,40}?(?:هو[ \\t]*[:=—-]?|:|—|-|=)[ \\t]*([0-9A-Za-z]{4,10})(?![0-9A-Za-z])"),
        Regex("(?i)(?:رمز|كود)\\s+(?:التحقق|الأمان|التأكيد|الدخول|التفعيل)(?:\\s+[^0-9\\s\\n\\r]{1,15}){0,3}\\s+([0-9A-Za-z]{4,10})(?![0-9A-Za-z])"),
        Regex("(?i)(?<![0-9A-Za-z])([0-9A-Za-z]{4,10})\\s+هو\\s+(?:رمز|كود)\\s+(?:التحقق|الأمان|التأكيد|الدخول)(?![0-9A-Za-z])"),

        // 22. Turkish (forward & reverse)
        Regex("(?iu)(?<![\\p{L}\\p{Nd}])(?:doğrulama|dogrulama|onay|aktivasyon|giriş|giris|güvenlik|guvenlik|uygulaması)\\s+(?:kodu(?:nuz|n)?|şifre(?:niz|n)?)\\s*(?:[:=—–-]|dur|dir)?\\s*([0-9A-Za-z]{4,10})(?![0-9A-Za-z])"),
        Regex("(?iu)(?<![\\p{L}\\p{Nd}])(?:şifreniz|kodunuz)[ \\t:=—–-]{0,3}([0-9A-Za-z]{4,10})(?![0-9A-Za-z])"),
        Regex("(?iu)(?<![0-9A-Za-z])([0-9A-Za-z]{4,10})\\s+(?:doğrulama|dogrulama|onay|güvenlik)\\s+(?:kodunuz(?:dur)?|kodu)(?![0-9A-Za-z])"),

        // 23. Vietnamese
        Regex("(?i)(?:mã\\s+(?:xác\\s+minh|xác\\s+thực|xác\\s+nhận|bảo\\s+mật|otp))[^0-9:=\\-\\n\\r]{0,30}(?:là|:|-|=)[ \\t]*([0-9A-Za-z]{4,10})(?![0-9A-Za-z])"),

        // 24. Indonesian / Malay (forward & reverse)
        Regex("(?i)\\b(?:kode|kod)\\s+(?:verifikasi|keselamatan|pengesahan|konfirmasi|otp|keamanan|rahasia|rahsia|akses|login)[^0-9:=\\-\\n\\r]{0,35}(?:adalah|:|-|=)?[ \\t]*([0-9A-Za-z]{4,10})\\b"),
        Regex("(?i)\\b([0-9A-Za-z]{4,10})\\s+adalah\\s+kode\\s+(?:verifikasi|otp|keamanan)\\b"),

        // 25. Marathi (forward & reverse)
        Regex("(?i)(?:ओटीपी|सत्यापन\\s+कोड|सुरक्षा\\s+कोड|गुप्त\\s+कोड|पडताळणी\\s+कोड|पडताळणी\\s+ओटीपी|डिलिव्हरी\\s+पिन|डिलिव्हरी\\s+ओटीपी|एकवेळचा\\s+पासवर्ड)[ \\t]*(?:आहे|वापरा|:|=|-)?[ \\t]*([0-9A-Za-z]{4,10})(?![0-9A-Za-z])"),
        Regex("(?iu)(?<![0-9A-Za-z])([0-9A-Za-z]{4,10})\\s+(?:हा\\s+)?(?:तुमचा\\s+)?(?:पडताळणी\\s+|सुरक्षा\\s+)?(?:ओटीपी|कोड)\\s+आहे(?![0-9A-Za-z])"),

        // 26. Telugu (forward & reverse, allows parenthetical info before :)
        Regex("(?i)(?:ధృవీకరణ\\s+కోడ్|ధ్రువీకరణ\\s+కోడ్|ఓటీపీ|భద్రతా\\s+కోడ్|రహస్య\\s+ఓటీపీ|వన్[- ]?టైమ్\\s+పాస్‌వర్డ్|ఒకసారి\\s+పాస్‌వర్డ్|డెలివరీ\\s+పిన్|ధృవీకరణ\\s+పిన్|పిన్)(?:\\s*\\([^()\\n\\r]{1,65}\\))?[ \\t]*(?:అయింది|ఉపయోగించండి|:|=|-)?[ \\t]*([0-9A-Za-z]{4,10})(?![0-9A-Za-z])"),
        Regex("(?iu)(?<![0-9A-Za-z])([0-9A-Za-z]{4,10})\\s+(?:మీ\\s+)?(?:ధృవీకరణ\\s+|ధ్రువీకరణ\\s+)?(?:ఓటీపీ|కోడ్)(?![0-9A-Za-z])"),

        // 27. Tamil (forward & reverse, allows parenthetical info before :)
        Regex("(?i)(?:சரிபார்ப்புக்\\s+குறியீடு|சரிபார்ப்பு\\s+குறியீடு|பாதுகாப்புக்\\s+குறியீடு|ஓடிபி|ரகசிய\\s+குறியீடு|ஒருமுறை\\s+கடவுச்சொல்|சரிபார்ப்பு\\s+பின்|டெலிவரி\\s+பின்|பின்|குறியீடு)(?:\\s*\\([^()\\n\\r]{1,65}\\))?[ \\t]*(?:ஆகும்|பயன்படுத்தவும்|:|=|-)?[ \\t]*([0-9A-Za-z]{4,10})(?![0-9A-Za-z])"),
        Regex("(?iu)(?<![0-9A-Za-z])([0-9A-Za-z]{4,10})\\s+(?:உங்கள்\\s+)?(?:சரிபார்ப்புக்\\s+|சரிபார்ப்பு\\s+)?(?:ஓடிபி|குறியீடு)(?![0-9A-Za-z])"),

        // 28. Gujarati (forward & reverse, allows parenthetical info before છે/:)
        Regex("(?i)(?:ચકાસણી\\s+કોડ|સુરક્ષા\\s+કોડ|વેરિફિકેશન\\s+કોડ|ઓટીપી|સિક્રેટ\\s+કોડ|વેરિફિકેશન\\s+પિન|ડિલિવરી\\s+પિન|વન[- ]?ટાઇમ\\s+પાસવર્ડ|કોડ)(?:\\s*\\([^()\\n\\r]{1,65}\\))?[ \\t]*(?:છે|વાપરો|:|=|-)?[ \\t]*([0-9A-Za-z]{4,10})(?![0-9A-Za-z])"),
        Regex("(?iu)(?<![0-9A-Za-z])([0-9A-Za-z]{4,10})\\s+(?:તમારો\\s+)?(?:ચકાસણી\\s+|વેરિફિકેશન\\s+)?(?:ઓટીપી|કોડ)\\s+છે(?![0-9A-Za-z])"),

        // 29. LAST RESORT: Any OTP/code/pin keyword directly before digits
        Regex("(?i)(?:otp|a-?otp|verification|code|pin|passcode)[ \\t]*[:\\-=\u2013#]?[ \\t]*([0-9]{4,8})(?![0-9A-Za-z])")
    )

    private fun safeLog(tag: String, msg: String) {
        try {
            android.util.Log.d(tag, msg)
        } catch (_: Throwable) {
            println("$tag: $msg")
        }
    }

    fun extractOtp(text: String): ExtractionResult? =
        extractOtp(null, null, text, null, 0L)

    fun extractOtp(subject: String?, bodyText: String?, bodyHtml: String?, receivedTimeMs: Long): ExtractionResult? =
        extractOtp(null, subject, bodyText, bodyHtml, receivedTimeMs)

    fun extractOtp(context: Context?, subject: String?, bodyText: String?, bodyHtml: String?, receivedTimeMs: Long): ExtractionResult? {
        return try {
            val rawText = if (!bodyText.isNullOrBlank()) bodyText.trim() else stripHtml(bodyHtml ?: "")
            val truncatedBody = rawText.take(50000)

            val hasSubjectDigit = !subject.isNullOrBlank() && subject.any { it.isDigit() }
            val hasBodyDigit = truncatedBody.isNotBlank() && truncatedBody.any { it.isDigit() }
            if (!hasSubjectDigit && !hasBodyDigit) return null

            // Try extracting from body first (where OTPs reside)
            var result: ExtractionResult? = null
            if (hasBodyDigit) {
                result = extractFromText(context, truncatedBody, receivedTimeMs)
            }
            
            // If not found in body, try subject
            if (result == null && hasSubjectDigit && !subject.isNullOrBlank()) {
                result = extractFromText(context, subject, receivedTimeMs)
            }

            // If not found separately, evaluate combined subject + body context
            if (result == null && !subject.isNullOrBlank() && truncatedBody.isNotBlank()) {
                result = extractFromText(context, "$subject\n$truncatedBody", receivedTimeMs)
            }
            
            result
        } catch (t: Throwable) {
            safeLog("OtpExtractor", "Error in extractOtp: ${t.message}")
            com.opensourcebhaiya.otpsync.utils.FileLogger.log(context, "[OtpExtractor] Error during extraction: ${t.message}")
            null
        }
    }

    private fun stripHtml(html: String): String {
        var text = html.replace(styleTagRegex, " ")
        text = text.replace(scriptTagRegex, " ")
        text = text.replace(invisibleCharsRegex, "")
        text = text.replace(blockTagRegex, "\n")
        text = text.replace(anyHtmlTagRegex, " ")
        text = text.replace("&nbsp;", " ", ignoreCase = true)
            .replace("&#160;", " ")
            .replace("&amp;", "&", ignoreCase = true)
            .replace("&lt;", "<", ignoreCase = true)
            .replace("&gt;", ">", ignoreCase = true)
            .replace("&quot;", "\"", ignoreCase = true)
            .replace("&#39;", "'")
            .replace("&apos;", "'", ignoreCase = true)
            .replace("&ndash;", "-", ignoreCase = true)
            .replace("&mdash;", "-", ignoreCase = true)
        text = numericHtmlEntityRegex.replace(text) { m ->
            val cp = m.groupValues[1].toIntOrNull()
            if (cp == 160 || cp == 8194 || cp == 8195 || cp == 8201) " "
            else if (cp != null && cp in 32..126) cp.toChar().toString()
            else " "
        }
        text = hexHtmlEntityRegex.replace(text) { m ->
            val cp = m.groupValues[1].toIntOrNull(16)
            if (cp == 0xA0) " " else if (cp != null && cp in 32..126) cp.toChar().toString() else " "
        }
        text = text.replace(multiSpaceRegex, " ")
        text = text.replace(multiNewlineRegex, "\n\n")
        return text.trim()
    }
    
    private fun normalizeText(text: String): String {
        var normalized = text

        // Convert non-ASCII digits to standard ASCII 0-9 using Unicode category check
        // This is the most robust approach - works for ALL scripts globally
        val sb0 = StringBuilder(normalized.length)
        for (ch in normalized) {
            val digitVal = Character.getNumericValue(ch)
            if (Character.getType(ch) == Character.DECIMAL_DIGIT_NUMBER.toInt() && digitVal in 0..9) {
                sb0.append('0' + digitVal)
            } else {
                sb0.append(ch)
            }
        }
        normalized = sb0.toString()

        // Replace smart quotes and dashes with standard ASCII
        normalized = normalized.replace("–", "-").replace("—", "-")
        normalized = normalized.replace("“", "\"").replace("”", "\"")
        normalized = normalized.replace("‘", "'").replace("’", "'")

        // Normalize all Unicode whitespace (e.g. non-breaking space \u00A0, narrow \u202F, ideographic \u3000) to standard ASCII space
        normalized = normalized.replace(unicodeWhitespaceRegex, " ")

        // Strip Android SMS Retriever prefixes like "[#]", "<#>" at start or before digits
        normalized = normalized.replace(retrieverPrefixStartRegex, "")
        normalized = normalized.replace(retrieverPrefixBeforeDigitRegex, "")

        // Strip Google SMS Retriever 11-character hash tokens at the very end of messages (e.g. "281z5M+dN9a")
        normalized = normalized.replace(retrieverHashSuffixRegex, "")

        // 2. Collapse isolated single digits with newlines e.g. "0\n0\n6\n8\n0\n2" -> "006802"
        normalized = normalized.replace(verticalDigitsRegex) { m ->
            m.groupValues.drop(1).filter { it.isNotEmpty() }.joinToString("")
        }

        // 3. Collapse isolated single digits with spaces e.g. "0 0 6 8 0 2" -> "006802", "0   0   6   8   0   2" -> "006802"
        normalized = normalized.replace(spacedSingleDigitsRegex) { m ->
            m.groupValues.drop(1).filter { it.isNotEmpty() }.joinToString("")
        }

        // 4. Collapse separated by dot/bullet/dash: "0-0-6-8-0-2" or "0·0·6·8·0·2"
        normalized = normalized.replace(symbolSeparatedDigitsRegex) { m ->
            m.groupValues.drop(1).filter { it.isNotEmpty() }.joinToString("")
        }

        // 4.5 Mask universal toll-free and helpline numbers BEFORE chunkedDigitsRegex collapses hyphenated numbers (e.g. 1-800-123-4567)
        normalized = normalized.replace(helplineMaskRegex, "[HELPLINE]")
        normalized = normalized.replace(contactHelplineMaskRegex) { m ->
            "${m.groupValues[1]} [HELPLINE]"
        }

        // 5. Collapse 2-4 digit chunks separated by hyphens or spaces up to 10 total digits: e.g. "849-201-92" -> "84920192", "829-104" -> "829104", "392 810" -> "392810"
        normalized = normalized.replace(chunkedDigitsRegex) { m ->
            val g1 = m.groupValues[1]
            val g2 = m.groupValues[2]
            val g3 = m.groupValues[3]
            val isYearRange = g1.length == 4 && (g1.startsWith("19") || g1.startsWith("20")) && g2.length == 2 && g3.isEmpty()
            val isIsoOrCalendarDate = (g1.length == 4 && (g1.startsWith("19") || g1.startsWith("20")) && (g2.toIntOrNull() in 1..12) && (g3.toIntOrNull() in 1..31)) ||
                (g3.length == 4 && (g3.startsWith("19") || g3.startsWith("20")) && (g2.toIntOrNull() in 1..12) && (g1.toIntOrNull() in 1..31))
            if (isYearRange || isIsoOrCalendarDate) {
                m.value
            } else {
                val joined = m.groupValues.drop(1).filter { it.isNotEmpty() }.joinToString("")
                if (joined.length in 4..10) joined else m.value
            }
        }

        // 6. Normalize brackets wrapping codes: e.g. "[492018]" -> " 492018 ", "【492018】" -> " 492018 "
        normalized = normalized.replace(wrappedBracketsRegex, " $1 ")

        // 7. Strip invisible unicode characters
        normalized = normalized.replace(invisibleCharsRegex, "")

        // 8. Normalize quotes and brackets wrapping codes
        normalized = normalized.replace(leadingQuoteRegex, " ")
        normalized = normalized.replace(trailingQuoteRegex, " ")

        // 9. Second pass helpline masking after chunkedDigitsRegex in case compact numbers formed
        normalized = normalized.replace(helplineMaskRegex, "[HELPLINE]")
        normalized = normalized.replace(contactHelplineMaskRegex) { m ->
            "${m.groupValues[1]} [HELPLINE]"
        }
        return normalized
    }

    private fun isLikelyYear(candidate: String, text: String, startPos: Int): Boolean {
        if (candidate.length != 4 || !candidate.all { it.isDigit() }) return false
        val yearVal = candidate.toIntOrNull() ?: return false
        if (yearVal !in 1900..2099) return false

        // Check surrounding 40 characters for date/copyright markers in multiple languages
        val windowStart = maxOf(0, startPos - 40)
        val windowEnd = minOf(text.length, startPos + candidate.length + 40)
        val window = text.substring(windowStart, windowEnd).lowercase()

        if (window.contains("©") || window.contains("copyright") || window.contains("all rights") ||
            window.contains("since") || window.contains("year") || window.contains("valid till") ||
            window.contains("expiry") || window.contains("expires") || window.contains("expira") ||
            window.contains("año") || window.contains("année") || window.contains("jahr") ||
            window.contains("anno") || window.contains("год") || window.contains("年")) {
            return true
        }

        val months = listOf(
            "jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec",
            "ene", "abr", "ago", "dic", "mai", "août", "okt"
        )
        if (months.any { window.contains(it) }) {
            return true
        }

        // Preceded or followed by / or - (e.g. 15/10/2026 or 2026-10-15)
        if (startPos > 0 && (text[startPos - 1] == '/' || text[startPos - 1] == '-')) return true
        val afterPos = startPos + candidate.length
        if (afterPos < text.length && (text[afterPos] == '/' || text[afterPos] == '-')) return true

        // If it's a current or recent year (2015..2035) and NOT preceded by an explicit OTP assignment phrase:
        if (yearVal in 2015..2035) {
            val prefix60 = text.substring(maxOf(0, startPos - 60), startPos).lowercase()
            val hasExplicitAssignment = prefix60.contains("otp is") || prefix60.contains("otp:") ||
                                       prefix60.contains("code is") || prefix60.contains("code:") ||
                                       prefix60.contains("passcode is") || prefix60.contains("passcode:") ||
                                       prefix60.contains("verification code") || prefix60.contains("security code") ||
                                       prefix60.contains("login code") || prefix60.contains("código") ||
                                       prefix60.contains("pin is") || prefix60.contains("pin:") ||
                                       prefix60.contains("código es") || prefix60.contains("código:") ||
                                       prefix60.contains("code est") ||
                                       prefix60.contains("otp") || prefix60.contains("passcode") ||
                                       prefix60.contains("код") || prefix60.contains("कोड")
            if (!hasExplicitAssignment) return true
        }

        return false
    }

    private fun isMaskedCardOrAccount(text: String, startPos: Int): Boolean {
        val prefix = text.substring(maxOf(0, startPos - 35), startPos).lowercase()
        // If candidate is preceded by explicit OTP keyword, it is definitely an OTP, not a masked card/account!
        if (explicitOtpPrefixRegex.containsMatchIn(prefix)) {
            return false
        }
        // Matches "ending 4821", "terminada en 4821", "terminata con 4821", "card ending 4821", "a/c ending 4821", "**4821", "xx4821", "المنتهي برقم"
        return maskedCardRegex.containsMatchIn(prefix) || repeatedMaskRegex.containsMatchIn(prefix)
    }

    private fun isAmountOrCurrency(text: String, startPos: Int, length: Int): Boolean {
        if (startPos > 0) {
            val prevChar = text[startPos - 1]
            if (prevChar == '₹' || prevChar == '$' || prevChar == '€' || prevChar == '£' || prevChar == '¥' || prevChar == '.') return true
        }
        val prefix = text.substring(maxOf(0, startPos - 20), startPos).lowercase()
        if (currencyPrefixRegex.containsMatchIn(prefix)) return true

        val afterPos = startPos + length
        if (afterPos < text.length) {
            val suffix = text.substring(afterPos, minOf(text.length, afterPos + 10)).lowercase()
            if (suffix.startsWith(".00") || suffix.startsWith("/-") || currencySuffixRegex.containsMatchIn(suffix)) return true
        }
        return false
    }

    private fun isIdentifierOrReference(text: String, startPos: Int): Boolean {
        val prefix = text.substring(maxOf(0, startPos - 35), startPos).lowercase()
        // If candidate is preceded by explicit OTP keyword, it is definitely an OTP!
        if (explicitOtpPrefixRegex.containsMatchIn(prefix)) {
            return false
        }
        return referencePrefixRegex.containsMatchIn(prefix)
    }

    private fun isPincode(text: String, startPos: Int, candidate: String): Boolean {
        if (candidate.length !in 4..6 || !candidate.all { it.isDigit() }) return false
        val prefix = text.substring(maxOf(0, startPos - 25), startPos).lowercase()
        return pincodePrefixRegex.containsMatchIn(prefix)
    }

    private fun isPhoneNumber(text: String, startPos: Int, candidate: String): Boolean {
        // Universal toll-free and helpline prefixes worldwide (India, US, UK, EU, etc.)
        val tollFreePrefixes = listOf(
            "1800", "1860", "1600", "0800", "0808", "0845", "0870"
        )
        if (tollFreePrefixes.any { candidate.startsWith(it) }) {
            return true
        }

        // A 4, 5, or 6 digit number is almost certainly an OTP rather than a full phone number.
        // Full phone numbers/mobile numbers are typically 7 to 14 digits worldwide.
        if (candidate.length in 4..6 && candidate.all { it.isDigit() }) {
            // Check if candidate is directly embedded in a formatted phone number (e.g., "+1-800-201-3730" or "(555) 201-3734")
            val windowStart = maxOf(0, startPos - 20)
            val windowEnd = minOf(text.length, startPos + candidate.length + 20)
            val window = text.substring(windowStart, windowEnd)

            if (usIntlPhoneRegex.containsMatchIn(window)) return true
            if (groupedPhoneRegex.containsMatchIn(window)) return true
            if (startPos > 0 && text[startPos - 1] == '-' && startPos > 1 && text[startPos - 2].isDigit()) {
                val digitsInWindow = window.count { it.isDigit() }
                if (digitsInWindow >= 7) return true
            }
            return false
        }

        // For 7+ digit candidates: Look back 80 characters for helpline/contact indicators
        val prefix80 = text.substring(maxOf(0, startPos - 80), startPos).lowercase()
        // Do NOT match bare "phone" because "phone number verification" is a standard OTP phrase!
        val helplineKeywordMatch = helplineKeywordRegex.containsMatchIn(prefix80)
        if (helplineKeywordMatch) {
            // Unless there is an explicit OTP assignment intervening before candidate
            val explicitOtpBeforeCandidate = explicitOtpBefore7PlusRegex.containsMatchIn(prefix80)
            if (!explicitOtpBeforeCandidate) {
                return true
            }
        }

        // Check if candidate is embedded in or adjacent to a telephone/toll-free number
        val windowStart = maxOf(0, startPos - 25)
        val windowEnd = minOf(text.length, startPos + candidate.length + 25)
        val window = text.substring(windowStart, windowEnd)

        // Toll-free and phone patterns: 1800-xxx-xxxx, 1860-xxx-xxxx, 1-800-xxx-xxxx, (xxx) xxx-xxxx
        if (tollFreeWindowRegex.containsMatchIn(window)) return true
        if (usIntlPhoneRegex.containsMatchIn(window)) return true
        if (groupedPhoneRegex.containsMatchIn(window)) return true

        // Toll-free numbers separated by slashes: e.g. 18001234 / 18002100 / 1800111101
        if (slashPhoneRegex.containsMatchIn(window)) return true

        // Directly attached by hyphen: e.g. "103-4786" where 103 is preceded by digits
        if (startPos > 0 && text[startPos - 1] == '-' && startPos > 1 && text[startPos - 2].isDigit()) {
            val digitsInWindow = window.count { it.isDigit() }
            if (digitsInWindow >= 7) return true
        }

        return false
    }

    private fun isPostTransactionReceipt(text: String): Boolean {
        val lower = text.lowercase()
        
        // Positive markers of completed post-transaction notifications / bank receipts
        val hasCompletedMarkers = listOf(
            "has been credited", "has been debited", "is credited to", "is debited from",
            "credited to your account", "debited from your account", "credited to a/c", "debited from a/c",
            "total available balance", "available balance", "avl bal", "clear balance",
            "transaction status: successful", "transaction status successful", "transaction successful",
            "transaction details are as follows", "fund transfer successful", "payment successful",
            "transfer successful", "payment received", "payment of inr", "money received",
            "votre compte a été crédité", "votre compte a été débité", "virement effectué",
            "ha sido acreditado", "ha sido debitado", "transferencia exitosa", "pago exitoso",
            "wurde gutgeschrieben", "wurde abgebucht", "überweisung erfolgreich",
            "stato transazione: eseguita", "bonifico effettuato",
            "खाते में जमा", "खाते से निकाले गए", "लेन-देन सफल", "सफलतापूर्वक ट्रांसफर",
            "결제알림", "승인완료", "결제가 완료"
        ).any { lower.contains(it) }

        if (!hasCompletedMarkers) return false

        // Check if there is an active OTP requirement to approve/authorize an action
        val hasPendingOtpRequirement = listOf(
            "use otp", "enter otp", "otp is", "your otp", "secret otp", "otp for",
            "otp to", "otp required", "share delivery otp", "código para autorizar",
            "pour autoriser", "pour valider", "um die transaktion zu bestätigen",
            "सत्यापित करने के लिए ओटीपी", "लेन-देन के लिए ओटीपी", "ओटीपी दर्ज करें"
        ).any { lower.contains(it) } || pendingOtpInReceiptRegex.containsMatchIn(lower)

        return !hasPendingOtpRequirement
    }

    private fun isLikelyTimestampOrFilename(candidate: String, text: String, startPos: Int): Boolean {
        if (candidate.length != 6 || !candidate.all { it.isDigit() }) return false
        val windowStart = maxOf(0, startPos - 35)
        val windowEnd = minOf(text.length, startPos + candidate.length + 35)
        val window = text.substring(windowStart, windowEnd).lowercase()

        // Filename patterns like Screenshot_2026-11-21-131742, Screenshot 2026-11-..., IMG_20261121_131742, or file size markers
        if (window.contains("screenshot") || window.contains("screen capture") || 
            window.contains("img_") || window.contains("vid_") || window.contains("photo") || 
            window.contains(".jpg") || window.contains(".png") || window.contains(".mp4") ||
            window.contains(" kb") || window.contains(" mb")) {
            return true
        }

        // Date-timestamp pattern: e.g. 20261121-131742 or 2026-11-21-131742
        if (dateTimestampFileRegex.findAll(window).any { it.groupValues[1] == candidate }) {
            return true
        }

        return false
    }

    private fun isInsideUuidOrCompoundId(text: String, startPos: Int, length: Int): Boolean {
        val windowStart = maxOf(0, startPos - 40)
        val windowEnd = minOf(text.length, startPos + length + 40)
        val window = text.substring(windowStart, windowEnd)
        val relStart = startPos - windowStart
        val relEnd = relStart + length

        fun overlaps(m: MatchResult): Boolean = relStart < m.range.last + 1 && relEnd > m.range.first

        if (uuidRegex.findAll(window).any { overlaps(it) }) return true
        if (compoundHexIdRegex.findAll(window).any { overlaps(it) }) return true
        if (isoDateRegex.findAll(window).any { overlaps(it) }) return true

        // Directly attached inside hyphenated alphanumeric hex token (e.g. "c4ab-8525" or "8525-8f80")
        val hasHyphenBeforeHex = startPos >= 2 && text[startPos - 1] == '-' &&
            text.substring(maxOf(0, startPos - 9), startPos - 1).let { seg ->
                seg.any { it in 'a'..'f' || it in 'A'..'F' } && seg.any { it.isDigit() }
            }
        val after = startPos + length
        val hasHyphenAfterHex = after + 1 < text.length && text[after] == '-' &&
            text.substring(after + 1, minOf(text.length, after + 9)).let { seg ->
                seg.any { it in 'a'..'f' || it in 'A'..'F' } && seg.any { it.isDigit() }
            }
        return hasHyphenBeforeHex || hasHyphenAfterHex
    }

    private fun isNonOtpSystemNotice(text: String): Boolean {
        val lower = text.lowercase()
        val hasNoticeMarkers = listOf(
            "iarc content ratings", "live rating notice", "global rating id", "iarc certificate id",
            "rating authority", "iarc advertising and marketing guidelines",
            "app status: rejected", "policy status", "invalid privacy policy", "submit an appeal",
            "changes to your app weren't published", "issue details", "see issue details",
            "syncing new emails", "your password was changed"
        ).any { lower.contains(it) }

        if (!hasNoticeMarkers) return false
        return !pendingOtpInNoticeRegex.containsMatchIn(lower)
    }

    private fun getCandidateRejectionReason(
        candidate: String,
        text: String,
        startPos: Int,
        isHighConfidenceAnchor: Boolean = false
    ): String? {
        // Supported OTP length range: 4 to 10 characters
        if (candidate.length !in 4..10) return "Length ${candidate.length} not in 4..10"

        val letterCount = candidate.count { it.isLetter() }
        val digitCount = candidate.count { it.isDigit() }

        // Authentic authentication OTPs globally MUST contain at least one digit!
        // Pure letter words (FRAUD, ALERT, CYBER, POLICE, REPORT, HELPLINE) are regulatory/security disclaimers, NEVER OTPs.
        if (digitCount == 0) {
            return "Pure letter candidate rejected (OTPs must contain at least 1 digit: '$candidate')"
        }

        // Security / Regulatory / Version-number words blacklist (defense in depth)
        val warningWords = setOf(
            "FRAUD", "CYBER", "ALERT", "REPORT", "POLICE", "CRIME", "HELPLINE", "BEWARE",
            "AWARE", "BLOCKED", "SUSPICIOUS", "NEVER", "SHARE", "WARNING", "CAUTION",
            "NOTICE", "CUSTOMER", "SUPPORT", "SERVICE", "BANK", "CALL", "DIAL", "URGENT",
            "VERIFY", "SECRET", "VALID", "SECURITY", "SAFETY", "DONOT", "ATTENTION",
            "COVID19", "TIER1", "FORM1", "STEP1", "PART1", "LINE1", "PAGE1",
            "HTTP1", "HTTP2", "SHA1", "SHA256", "UTF8", "TLS12", "IPV4", "IPV6", "WIN10", "WIN11"
        )
        if (warningWords.contains(candidate.uppercase())) {
            return "Candidate matches security warning/technical identifier ($candidate)"
        }

        // Filter out mixed-case strings (like SMS Retriever hashes: Df9YrqIZHWd, FA+9qP15k7j)
        // Authentic alphanumeric OTPs (e.g. Battle.net N2F6T6 / L65XL2, Steam Guard 9RF2K) are purely uppercase or digits!
        if (letterCount > 0 && candidate.any { it.isLowerCase() } && candidate.any { it.isUpperCase() }) {
            return "Mixed-case string rejected (SMS retriever hash)"
        }

        // Mixed letters: high-confidence anchors (e.g. Battle.net / security code) allow >= 1 digit with pure uppercase;
        // unanchored Phase 2 matches still require >= 2 digits unless 5-char token (e.g. Steam Guard).
        if (letterCount > 0) {
            val allLettersUpper = candidate.all { !it.isLetter() || it.isUpperCase() }
            if (isHighConfidenceAnchor) {
                if (!allLettersUpper && digitCount < 2) return "Lowercase mixed candidate requires >= 2 digits"
            } else if (digitCount < 2 && candidate.length != 5) {
                return "Mixed letter candidate has < 2 digits and length != 5"
            }
        }

        if (isInsideUuidOrCompoundId(text, startPos, candidate.length)) return "Matches UUID segment or compound hex/date identifier"
        if (!isHighConfidenceAnchor && candidate.length >= 9 && candidate.all { it.isDigit() }) {
            val prefix80 = text.substring(maxOf(0, startPos - 80), startPos).lowercase()
            if (!explicitOtpBefore7PlusRegex.containsMatchIn(prefix80)) {
                return "Unanchored 9-10 digit numeric identifier rejected"
            }
        }
        if (isLikelyTimestampOrFilename(candidate, text, startPos)) return "Matches timestamp or screenshot/media filename"
        if (isLikelyYear(candidate, text, startPos)) return "Matches calendar year (isLikelyYear)"
        if (isMaskedCardOrAccount(text, startPos)) return "Matches masked card or account number"
        if (isAmountOrCurrency(text, startPos, candidate.length)) return "Matches monetary amount or currency"
        if (isIdentifierOrReference(text, startPos)) return "Matches reference or transaction ID"
        if (startPos > 0) {
            val prefix10 = text.substring(maxOf(0, startPos - 10), startPos)
            val isWebOtp = webOtpSuffixRegex.containsMatchIn(text.substring(maxOf(0, startPos - 100), startPos))
            if (!isWebOtp && hashtagPrefixRegex.containsMatchIn(prefix10)) return "Matches hashtag/tracking code"
        }
        if (isPincode(text, startPos, candidate)) return "Matches postal pincode"
        if (isPhoneNumber(text, startPos, candidate)) return "Matches phone/helpline number"
        // Reject candidates embedded in URL paths or web links (e.g. example.com/t/928301)
        if (startPos > 0 && text[startPos - 1] == '/') {
            val prefix40 = text.substring(maxOf(0, startPos - 40), startPos)
            if (prefix40.contains("http") || prefix40.contains("www.") || prefix40.contains(".com") || 
                prefix40.contains(".in") || prefix40.contains(".org") || prefix40.contains(".io") || 
                prefix40.contains(".me") || prefix40.contains(".co") || prefix40.contains(".net") || 
                prefix40.contains("//")) {
                return "Matches URL path or web link"
            }
        }
        val afterPos = startPos + candidate.length
        if (afterPos < text.length && (text[afterPos] == '/' || text[afterPos] == '?' || text[afterPos] == '&')) {
            val prefix40 = text.substring(maxOf(0, startPos - 40), startPos)
            if (prefix40.contains("http") || prefix40.contains("www.") || prefix40.contains(".com") || prefix40.contains("//")) {
                return "Matches URL query or path"
            }
        }
        return null
    }

    private fun isAfterFooter(text: String, position: Int): Boolean {
        val beforeText = text.substring(0, position).lowercase()
        if (beforeText.contains("----") || beforeText.contains("____")) return true
        return footerBoundaries.any { beforeText.contains(it) }
    }

    private fun extractFromText(context: Context?, text: String, receivedTimeMs: Long): ExtractionResult? {
        if (text.isBlank() || !text.any { it.isDigit() }) return null
        val normalized = normalizeText(text)
        if (!normalized.any { it.isDigit() }) return null

        com.opensourcebhaiya.otpsync.utils.FileLogger.log(context, "[OtpExtractor] --- EVALUATING TEXT (length=${normalized.length}) ---")

        if (isPostTransactionReceipt(normalized)) {
            safeLog("OtpExtractor", "Message is a completed post-transaction alert/receipt without pending OTP.")
            com.opensourcebhaiya.otpsync.utils.FileLogger.log(context, "[OtpExtractor] Rejected: Message is a post-transaction receipt/alert without pending OTP.")
            return null
        }

        if (isNonOtpSystemNotice(normalized)) {
            safeLog("OtpExtractor", "Message is a system/policy/rating notice without pending OTP.")
            com.opensourcebhaiya.otpsync.utils.FileLogger.log(context, "[OtpExtractor] Rejected: Message is a non-OTP system/policy/rating notice.")
            return null
        }

        // ══════════════════════════════════════════════════════════════════════════
        // PHASE 1: HIGH-CONFIDENCE ANCHOR MATCHING (Instant, 100% precision)
        // ══════════════════════════════════════════════════════════════════════════
        for (pattern in anchorPatterns) {
            for (match in pattern.findAll(normalized)) {
                val candidate = match.groupValues[1]
                val startPos = match.groups[1]?.range?.first ?: match.range.first
                val rejectionReason = getCandidateRejectionReason(candidate, normalized, startPos, isHighConfidenceAnchor = true)
                if (rejectionReason == null) {
                    com.opensourcebhaiya.otpsync.utils.FileLogger.log(context, "[OtpExtractor] Phase 1 Anchor Matched (length=${candidate.length})")
                    safeLog("OtpExtractor", "Phase 1 Anchor Matched (length=${candidate.length})")
                    return ExtractionResult(candidate, extractExpiry(normalized, receivedTimeMs))
                } else {
                    com.opensourcebhaiya.otpsync.utils.FileLogger.log(context, "[OtpExtractor] Phase 1 candidate (length=${candidate.length}) rejected: $rejectionReason")
                }
            }
        }
        // ══════════════════════════════════════════════════════════════════════════════
        // PHASE 2: CONTEXTUAL SCORED EVALUATION (For multi-line, formatted emails)
        // ══════════════════════════════════════════════════════════════════════════════
        // Strip app self-references ("OTP Sync") and banking security disclaimers so mentioning "OTP Sync"
        // in Play Console / IARC / GitHub emails never creates false genuine-keyword triggers.
        var evalText = normalized.replace(appBrandNeutralizeRegex, " ")
        evalText = evalText.replace(disclaimerStripRegex1, " ")
        evalText = evalText.replace(disclaimerStripRegex2, " ")
        evalText = evalText.replace(couponStripRegex, " ")

        // Strict gate: If the message contains ZERO genuine OTP keywords, return null immediately (single-pass regex).
        val hasGenuineKeyword = asciiGenuineCombinedRegex.containsMatchIn(evalText) ||
            nonAsciiGenuineKeywords.any { evalText.contains(it, ignoreCase = true) }

        val hasContextualProximity = !hasGenuineKeyword && (
            asciiProximityCombinedRegex.findAll(evalText).any { m ->
                val contextWindow = evalText.substring(maxOf(0, m.range.first - 50), minOf(evalText.length, m.range.first + 50)).lowercase()
                contextWindowWords.any { contextWindow.contains(it) }
            } ||
            nonAsciiProximityKeywords.any { kw ->
                val idx = evalText.indexOf(kw, 0, ignoreCase = true)
                if (idx >= 0) {
                    val contextWindow = evalText.substring(maxOf(0, idx - 50), minOf(evalText.length, idx + 50)).lowercase()
                    contextWindowWords.any { contextWindow.contains(it) }
                } else false
            }
        )

        if (!hasGenuineKeyword && !hasContextualProximity) {
            safeLog("OtpExtractor", "No genuine OTP trigger phrases found. Message is not an OTP.")
            com.opensourcebhaiya.otpsync.utils.FileLogger.log(context, "[OtpExtractor] Rejected: Message contains no genuine OTP trigger.")
            return null
        }

        val matches = numberCandidateRegex.findAll(normalized).toList()
        if (matches.isEmpty()) return null

        // Lazily compute genuine keyword positions ONCE only if at least one candidate survives rejection checks
        val keywordSearchText = normalized.replace(appBrandNeutralizeRegex, "        ")
        val genuinePositions: List<Int> by lazy {
            val positions = ArrayList<Int>(16)
            asciiGenuineCombinedRegex.findAll(keywordSearchText).forEach { m ->
                positions.add(m.range.first)
            }
            for (kw in nonAsciiGenuineKeywords) {
                var idx = keywordSearchText.indexOf(kw, 0, ignoreCase = true)
                while (idx != -1) {
                    positions.add(idx)
                    idx = keywordSearchText.indexOf(kw, idx + 1, ignoreCase = true)
                }
            }
            positions
        }

        var bestMatch: String? = null
        var highestScore = Int.MIN_VALUE

        for (match in matches) {
            val candidate = match.groupValues[1]
            val startPos = match.range.first

            val letterCount = candidate.count { it.isLetter() }

            val rejectionReason = getCandidateRejectionReason(candidate, normalized, startPos, isHighConfidenceAnchor = false)
            if (rejectionReason != null) {
                com.opensourcebhaiya.otpsync.utils.FileLogger.log(context, "[OtpExtractor] Candidate (length=${candidate.length}) at pos $startPos rejected: $rejectionReason")
                continue
            }

            var score = 0

            // 1. Length scoring
            when (candidate.length) {
                6 -> score += 120 // Most common (Google, banks, 2FA)
                8 -> score += 80  // Banking, Apple, Epic Games
                4 -> score += 70  // Uber, WhatsApp, SMS
                5 -> score += 60  // Steam Guard, Telegram
                7 -> score += 60  // European banks
                else -> score += 40
            }

            // 2. Pure digits bonus
            if (letterCount == 0) {
                score += 60
            } else {
                score += 30
            }

            // 3. Proximity to genuine OTP keyword
            var minDistance = Int.MAX_VALUE
            for (pos in genuinePositions) {
                val dist = kotlin.math.abs(startPos - pos)
                if (dist < minDistance) minDistance = dist
            }

            when {
                minDistance <= 25 -> score += 200
                minDistance <= 60 -> score += 120
                minDistance <= 120 -> score += 50
                minDistance > 200 -> score -= 150
            }

            // 4. Isolated line bonus: Code appearing on its own line in multi-line emails
            val beforeCandidate = normalized.substring(maxOf(0, startPos - 2), startPos)
            val afterCandidate = normalized.substring(startPos + candidate.length, minOf(normalized.length, startPos + candidate.length + 2))
            if ((beforeCandidate.contains("\n") || startPos == 0) && (afterCandidate.contains("\n") || afterCandidate.isBlank())) {
                score += 80
                com.opensourcebhaiya.otpsync.utils.FileLogger.log(context, "[OtpExtractor]   -> +80 (Isolated line bonus)")
            }

            // 5. Footer penalty
            if (isAfterFooter(normalized, startPos)) {
                score -= 300
            }

            com.opensourcebhaiya.otpsync.utils.FileLogger.log(context, "[OtpExtractor] Candidate (length=${candidate.length}) pos $startPos => Total Score: $score")

            if (score > highestScore) {
                highestScore = score
                bestMatch = candidate
            }
        }

        // Must achieve threshold: for short messages (SMS, RCS, notifications <= 300 chars) threshold is 30 for numeric codes, for long emails 100
        val bestCandidateDigitCount = bestMatch?.count { it.isDigit() } ?: 0
        val minRequiredScore = if (normalized.length <= 300 && bestCandidateDigitCount > 0) 30 else 100
        if (bestMatch != null && highestScore >= minRequiredScore) {
            safeLog("OtpExtractor", "Scored Engine Selected (length=${bestMatch.length}) with score $highestScore (threshold $minRequiredScore)")
            com.opensourcebhaiya.otpsync.utils.FileLogger.log(context, "[OtpExtractor] Final Decision: Extracted code (length=${bestMatch.length}) with score $highestScore")
            return ExtractionResult(bestMatch, extractExpiry(normalized, receivedTimeMs))
        }

        return null
    }

    private fun extractExpiry(text: String, receivedTimeMs: Long): Long? {
        val baseTimeMs = if (receivedTimeMs > 0L) receivedTimeMs else System.currentTimeMillis()
        val nowMs = System.currentTimeMillis()
        var bestDiffMs: Long? = null

        fun considerDiff(rawDiffMs: Long) {
            if (rawDiffMs < 30_000L) return // Ignore <30s noise
            val bounded = rawDiffMs.coerceAtMost(60 * 60 * 1000L)
            if (bestDiffMs == null || bounded < bestDiffMs!!) {
                bestDiffMs = bounded
            }
        }

        expiryAbsolutePattern.find(text)?.let { match ->
            try {
                var hr = match.groupValues[1].toInt()
                val min = match.groupValues[2].toInt()
                val amPm = match.groupValues.getOrNull(3)?.uppercase() ?: ""
                if (hr in 0..23 && min in 0..59) {
                    if (amPm == "PM" && hr in 1..11) hr += 12
                    else if (amPm == "AM" && hr == 12) hr = 0
                    val calendar = java.util.Calendar.getInstance()
                    calendar.timeInMillis = baseTimeMs
                    calendar.set(java.util.Calendar.HOUR_OF_DAY, hr)
                    calendar.set(java.util.Calendar.MINUTE, min)
                    calendar.set(java.util.Calendar.SECOND, 0)
                    calendar.set(java.util.Calendar.MILLISECOND, 0)
                    var expMs = calendar.timeInMillis
                    if (expMs <= baseTimeMs) {
                        expMs += 24 * 60 * 60 * 1000L
                    }
                    val diffMs = expMs - baseTimeMs
                    if (diffMs in 60_000L..86_400_000L) {
                        considerDiff(diffMs)
                    }
                }
            } catch (_: Exception) { }
        }

        for (pattern in expiryRelativePatterns) {
            for (match in pattern.findAll(text)) {
                val amount = match.groupValues[1].toLongOrNull() ?: continue
                if (amount <= 0L) continue
                val unit = match.groupValues[2].lowercase()

                val multiplier = when {
                    unit.startsWith("sec") || unit == "s" || unit.startsWith("сек") ||
                        unit.startsWith("секунд") || unit.startsWith("segund") ||
                        unit.startsWith("second") || unit.startsWith("sek") ||
                        unit.startsWith("saniye") || unit == "detik" ||
                        unit.startsWith("秒") || unit.startsWith("초") ||
                        unit.startsWith("ث") || unit.contains("सेक") ||
                        unit.contains("সেক") || unit.contains("సెక") ||
                        unit.contains("வி") || unit.contains("સેક") -> 1000L
                    unit.startsWith("hour") || unit.startsWith("hr") || unit == "h" ||
                        unit.startsWith("hora") || unit.startsWith("heure") ||
                        unit.startsWith("stund") || unit == "std" || unit == "ore" ||
                        unit.startsWith("час") || unit == "ч" ||
                        unit.contains("時間") || unit.contains("小时") || unit.contains("小時") ||
                        unit == "시간" || unit.startsWith("ساع") || unit == "saat" ||
                        unit == "jam" || unit.contains("घंट") || unit == "तास" ||
                        unit.contains("ঘ") || unit.contains("గంట") ||
                        unit.contains("மணி") || unit.contains("કલાક") -> 60 * 60 * 1000L
                    else -> 60 * 1000L
                }
                considerDiff(amount * multiplier)
            }
        }

        if (expiryArabicDualMinuteRegex.containsMatchIn(text)) {
            considerDiff(2 * 60 * 1000L)
        }
        if (expiryArabicDualHourRegex.containsMatchIn(text)) {
            considerDiff(60 * 60 * 1000L)
        }

        val finalDiff = bestDiffMs ?: return null
        val calculated = baseTimeMs + finalDiff
        // Only reject timestamps that would already expire within 25s of current wall-clock time
        // (while still supporting baseTimeMs == 0L in deterministic unit tests!)
        if (receivedTimeMs > 0L && calculated < nowMs + 25_000L) {
            return null
        }
        return calculated
    }

    /**
     * Prevents OTP codes, OTP prompt phrases, or generic notification counts from ever
     * leaking into the displayed sender ("From") label on Android cards or Chrome toasts.
     */
    fun isInvalidOrOtpSender(candidate: String?, otpCode: String): Boolean {
        val trimmed = candidate?.trim() ?: return true
        if (trimmed.isEmpty()) return true
        val lower = trimmed.lowercase()

        val normalizedCandidate = trimmed.replace(Regex("[\\s-]+"), "")
        val normalizedOtp = otpCode.replace(Regex("[\\s-]+"), "")
        if (normalizedOtp.isNotEmpty()) {
            if (normalizedCandidate.equals(normalizedOtp, ignoreCase = true)) return true
            if (normalizedOtp.length >= 4 && normalizedCandidate.contains(normalizedOtp, ignoreCase = true)) return true
        }

        if (lower in setOf("gmail", "messages", "inbox", "mail", "outlook", "email", "sms", "otp sync", "warning", "alert", "notification", "null", "undefined")) {
            return true
        }
        if (trimmed.matches(Regex("^\\d{1,3}$"))) return true
        if (lower.matches(Regex("^\\d+\\s+(?:new|unread)?\\s*(?:messages?|emails?|mails?|notifications?|chats?).*"))) return true
        if (lower.matches(Regex("^(?:your\\s+)?(?:otp|aotp|verification|security|login|signin|sign-in|auth|authentication|passcode|pin|one[- ]time)\\b.*\\d+.*"))) {
            return true
        }
        return false
    }

    /**
     * Resolves a human-readable sender name, falling back from generic group counters or
     * OTP-containing titles to conversationTitle, subText, extracted brand tokens, or appName.
     */
    fun resolveCleanNotificationSender(
        rawSender: String?,
        otpCode: String,
        conversationTitle: String?,
        subText: String?,
        messageBody: String?,
        fallbackAppName: String
    ): String {
        val candidates = listOfNotNull(
            rawSender?.takeIf { !isInvalidOrOtpSender(it, otpCode) },
            conversationTitle?.takeIf { !isInvalidOrOtpSender(it, otpCode) },
            subText?.takeIf { !isInvalidOrOtpSender(it, otpCode) }
        )
        if (candidates.isNotEmpty()) {
            return candidates.first().trim()
        }
        val brand = messageBody?.let { body ->
            OtpTargetRouter.extractBrandTokens("", body)
                .firstOrNull { !isInvalidOrOtpSender(it, otpCode) }
                ?.replaceFirstChar { ch -> ch.uppercase() }
        }
        if (!brand.isNullOrBlank()) return brand
        val cleanFallback = fallbackAppName.trim()
        val fallbackContainsOtp = otpCode.replace(Regex("[\\s-]+"), "").let { norm ->
            norm.length >= 4 && cleanFallback.replace(Regex("[\\s-]+"), "").contains(norm, ignoreCase = true)
        }
        return if (cleanFallback.isNotBlank() && !fallbackContainsOtp && !cleanFallback.matches(Regex("^\\d+$"))) {
            cleanFallback
        } else {
            "OTP Sync"
        }
    }
}
