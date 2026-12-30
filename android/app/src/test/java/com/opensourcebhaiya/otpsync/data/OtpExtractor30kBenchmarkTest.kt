package com.opensourcebhaiya.otpsync.data

import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/**
 * Ultra-advanced 30,001-case multilingual OTP + timer + anti-decoy benchmark.
 * 1,579 adversarial test cases for EACH of the 19 supported AppLanguages (30,001 total).
 */
class OtpExtractor30kBenchmarkTest {

    private data class BenchCase(
        val lang: AppLanguage,
        val subject: String?,
        val body: String?,
        val html: String?,
        val expectedCode: String?,      // null => decoy/non-OTP MUST be rejected!
        val expectedTimerMinMs: Long?,  // null => don't require specific timer
        val expectedTimerMaxMs: Long?,
        val category: String
    )

    private fun toIndicDigits(ascii: String, zeroChar: Char): String {
        val sb = StringBuilder(ascii.length)
        for (ch in ascii) {
            if (ch in '0'..'9') sb.append((zeroChar.code + (ch - '0')).toChar()) else sb.append(ch)
        }
        return sb.toString()
    }

    private fun randDigits(rng: Random, len: Int): String {
        val sb = StringBuilder(len)
        // Avoid accidental 1800/1860/1600/1900 helpline prefix or 1900..2099 year in pure generated positives
        for (i in 0 until len) {
            val d = if (i == 0) 2 + rng.nextInt(7) else rng.nextInt(10)
            sb.append(('0'.code + d).toChar())
        }
        val res = sb.toString()
        return if (res.startsWith("19") || res.startsWith("20")) "7" + res.substring(1) else res
    }

    private fun randAlnumOtp(rng: Random): String {
        val letters = "ABCDEFGHJKLMNPQRSTUVWXYZ"
        val digits = "23456789"
        val chars = ArrayList<Char>(6)
        chars.add(letters[rng.nextInt(letters.length)])
        chars.add(letters[rng.nextInt(letters.length)])
        chars.add(digits[rng.nextInt(digits.length)])
        chars.add(digits[rng.nextInt(digits.length)])
        chars.add(letters[rng.nextInt(letters.length)])
        chars.add(digits[rng.nextInt(digits.length)])
        chars.shuffle(rng)
        return chars.joinToString("")
    }

    private data class LangTemplates(
        val codeBeforeTimer: (String, String, Int, String, String, String) -> String,
        val timerPhrases: List<Pair<String, Pair<Long, Long>>>, // phrase (with %d) -> [minMs, maxMs]
        val htmlPrompt: (String, String) -> String,
        val reversePrompt: (String, String) -> String,
        val disclaimerPrefix: String,
        val postTxnDecoy: (String, String, String) -> String
    )

    private fun templatesFor(lang: AppLanguage): LangTemplates {
        return when (lang) {
            AppLanguage.EN -> LangTemplates(
                codeBeforeTimer = { code, brand, tVal, timer, amt, ref ->
                    "Your OTP for transaction of Rs. $amt at $brand (Order #$ref, Card **4821) is $code. $timer. Customer care: 1-800-555-0199."
                },
                timerPhrases = listOf(
                    "Valid for %d minutes" to (4 * 60_000L to 6 * 60_000L),
                    "Expires in %d mins" to (4 * 60_000L to 6 * 60_000L),
                    "Use within %d seconds" to (110_000L to 130_000L)
                ),
                htmlPrompt = { code, brand ->
                    "<div style='color:#fff'>Security alert for $brand:&nbsp;your verification code is:<br/><b>&nbsp;$code&nbsp;</b></div>"
                },
                reversePrompt = { code, brand -> "$code is your $brand login code. Never share your OTP with anyone." },
                disclaimerPrefix = "Safe banking tip: Bank will never ask for your password, PIN or OTP. ",
                postTxnDecoy = { amt, ref, brand ->
                    "Rs. $amt has been debited from your A/c XX4821 at $brand. Ref No: $ref. Total available balance: Rs. 54,200.00."
                }
            )
            AppLanguage.HI -> LangTemplates(
                codeBeforeTimer = { code, brand, _, timer, amt, ref ->
                    "$brand पर ₹$amt के लेनदेन (संदर्भ $ref) के लिए आपका ओटीपी $code है। $timer। संपर्क: 1800-123-4567"
                },
                timerPhrases = listOf(
                    "यह %d मिनट के लिए वैध है" to (4 * 60_000L to 6 * 60_000L),
                    "केवल %d मिनट तक वैध" to (4 * 60_000L to 6 * 60_000L),
                    "%d सेकंड में समाप्त" to (110_000L to 130_000L)
                ),
                htmlPrompt = { code, brand ->
                    "<div>$brand सत्यापन कोड:&nbsp;<b>${toIndicDigits(code, '०')}</b></div>"
                },
                reversePrompt = { code, _ -> "$code आपका सत्यापन कोड है। कभी भी साझा न करें।" },
                disclaimerPrefix = "सुरक्षा सलाह: बैंक कभी भी आपका ओटीपी साझा करने को नहीं कहता। ",
                postTxnDecoy = { amt, ref, brand ->
                    "आपके खाते से ₹$amt निकाले गए हैं ($brand)। संदर्भ: $ref। शेष राशि: ₹48,900।"
                }
            )
            AppLanguage.ES -> LangTemplates(
                codeBeforeTimer = { code, brand, _, timer, amt, ref ->
                    "Su código de verificación para $brand (Importe: EUR $amt, Pedido $ref) es $code. $timer. Ayuda: 900-123-456."
                },
                timerPhrases = listOf(
                    "Válido por %d minutos" to (4 * 60_000L to 6 * 60_000L),
                    "Expira en %d minutos" to (4 * 60_000L to 6 * 60_000L),
                    "Válido durante %d segundos" to (110_000L to 130_000L)
                ),
                htmlPrompt = { code, brand -> "<p>$brand clave de seguridad:&nbsp;<strong>$code</strong></p>" },
                reversePrompt = { code, _ -> "$code es tu código de verificación. No comparta esta clave." },
                disclaimerPrefix = "Aviso de seguridad: Jamás comparta su código con terceros. ",
                postTxnDecoy = { amt, ref, _ ->
                    "Su cuenta ha sido debitado por EUR $amt. Transferencia exitosa. Referencia $ref."
                }
            )
            AppLanguage.FR -> LangTemplates(
                codeBeforeTimer = { code, brand, _, timer, amt, ref ->
                    "Votre code de vérification $brand (Commande $ref, montant $amt EUR) est : $code. $timer."
                },
                timerPhrases = listOf(
                    "Valable pendant %d minutes" to (4 * 60_000L to 6 * 60_000L),
                    "Expire dans %d minutes" to (4 * 60_000L to 6 * 60_000L),
                    "Valable %d secondes" to (110_000L to 130_000L)
                ),
                htmlPrompt = { code, brand -> "<p>$brand code de sécurité&nbsp;:&nbsp;<span>$code</span></p>" },
                reversePrompt = { code, _ -> "$code est votre code de confirmation. Ne partagez pas ce code." },
                disclaimerPrefix = "Conseil de sécurité : Ne partagez jamais votre mot de passe. ",
                postTxnDecoy = { amt, ref, _ ->
                    "Votre compte a été débité de $amt EUR. Virement effectué. Référence : $ref."
                }
            )
            AppLanguage.DE -> LangTemplates(
                codeBeforeTimer = { code, brand, _, timer, amt, ref ->
                    "Ihr Bestätigungscode für $brand (Bestellung $ref, Betrag $amt EUR) lautet: $code. $timer."
                },
                timerPhrases = listOf(
                    "Gültig für %d Minuten" to (4 * 60_000L to 6 * 60_000L),
                    "Läuft ab in %d Minuten" to (4 * 60_000L to 6 * 60_000L),
                    "%d Sekunden gültig" to (110_000L to 130_000L)
                ),
                htmlPrompt = { code, brand -> "<div>$brand Sicherheitscode:&nbsp;<b>$code</b></div>" },
                reversePrompt = { code, _ -> "$code ist Ihr Bestätigungscode. Geben Sie diesen niemals weiter." },
                disclaimerPrefix = "Sicherheitshinweis: Geben Sie niemals Ihren PIN weiter. ",
                postTxnDecoy = { amt, ref, _ ->
                    "Ihr Konto wurde abgebucht: $amt EUR. Überweisung erfolgreich. Vorgang $ref."
                }
            )
            AppLanguage.PT -> LangTemplates(
                codeBeforeTimer = { code, brand, _, timer, amt, ref ->
                    "Seu código de verificação $brand (Pedido $ref, valor R$ $amt) é: $code. $timer."
                },
                timerPhrases = listOf(
                    "Válido por %d minutos" to (4 * 60_000L to 6 * 60_000L),
                    "Expira em %d minutos" to (4 * 60_000L to 6 * 60_000L),
                    "Válido por %d segundos" to (110_000L to 130_000L)
                ),
                htmlPrompt = { code, brand -> "<div>$brand código de segurança:&nbsp;<b>$code</b></div>" },
                reversePrompt = { code, _ -> "$code é o seu código de verificação para entrar." },
                disclaimerPrefix = "Aviso: Nunca compartilhe sua senha ou código. ",
                postTxnDecoy = { amt, ref, _ ->
                    "Transferência realizada R$ $amt. Referência $ref. Pedido concluído."
                }
            )
            AppLanguage.RU -> LangTemplates(
                codeBeforeTimer = { code, brand, _, timer, amt, ref ->
                    "Ваш проверочный код для $brand (заказ $ref, сумма $amt RUB): $code. $timer."
                },
                timerPhrases = listOf(
                    "Действителен в течение %d минут" to (4 * 60_000L to 6 * 60_000L),
                    "Истекает через %d мин" to (4 * 60_000L to 6 * 60_000L),
                    "Действителен %d секунд" to (110_000L to 130_000L)
                ),
                htmlPrompt = { code, brand -> "<div>$brand код подтверждения:&nbsp;<b>$code</b></div>" },
                reversePrompt = { code, _ -> "$code — ваш код подтверждения. Никому не сообщайте." },
                disclaimerPrefix = "Никому не сообщайте этот код. ",
                postTxnDecoy = { amt, ref, _ ->
                    "Сумма $amt RUB списана со счета. Заказ № $ref выполнен успешно."
                }
            )
            AppLanguage.JA -> LangTemplates(
                codeBeforeTimer = { code, brand, _, timer, amt, ref ->
                    "$brand の認証コード（注文番号 $ref、金額 ¥$amt）は $code です。$timer。"
                },
                timerPhrases = listOf(
                    "%d分間有効" to (4 * 60_000L to 6 * 60_000L),
                    "%d分以内にご入力ください" to (4 * 60_000L to 6 * 60_000L),
                    "%d秒間有効" to (110_000L to 130_000L)
                ),
                htmlPrompt = { code, brand -> "<div>$brand セキュリティコード：&nbsp;<b>$code</b></div>" },
                reversePrompt = { code, _ -> "$code が認証コードです。他人と共有しないでください。" },
                disclaimerPrefix = "ご注意：認証番号を他人に教えないでください。 ",
                postTxnDecoy = { amt, ref, brand ->
                    "$brand で ¥$amt の決済が完了しました。注文番号：$ref。"
                }
            )
            AppLanguage.ZH -> LangTemplates(
                codeBeforeTimer = { code, brand, _, timer, amt, ref ->
                    "【$brand】您的登录验证码为：$code（订单号 $ref，金额 $amt 元）。$timer，请勿泄露。"
                },
                timerPhrases = listOf(
                    "%d分钟内有效" to (4 * 60_000L to 6 * 60_000L),
                    "%d分钟有效" to (4 * 60_000L to 6 * 60_000L),
                    "%d秒内有效" to (110_000L to 130_000L)
                ),
                htmlPrompt = { code, brand -> "<div>$brand 安全验证码：&nbsp;<b>$code</b></div>" },
                reversePrompt = { code, _ -> "$code 是您的验证码，请勿转发。" },
                disclaimerPrefix = "安全提示：请勿将验证码告诉他人。 ",
                postTxnDecoy = { amt, ref, brand ->
                    "您在 $brand 支付金额 $amt 元已成功，订单号：$ref。"
                }
            )
            AppLanguage.AR -> LangTemplates(
                codeBeforeTimer = { code, brand, _, timer, amt, ref ->
                    "رمز التحقق الخاص بك في $brand (رقم المرجع $ref، مبلغ $amt) هو: $code. $timer."
                },
                timerPhrases = listOf(
                    "صالح لمدة %d دقائق" to (4 * 60_000L to 6 * 60_000L),
                    "ينتهي خلال %d دقائق" to (4 * 60_000L to 6 * 60_000L),
                    "خلال %d ثانية" to (110_000L to 130_000L)
                ),
                htmlPrompt = { code, brand -> "<div>$brand كود التحقق:&nbsp;<b>${toIndicDigits(code, '٠')}</b></div>" },
                reversePrompt = { code, _ -> "$code هو رمز التحقق الخاص بك. لا تشاركه مع أحد." },
                disclaimerPrefix = "تنبيه أمني: لا تشارك رمز التحقق مع أي شخص. ",
                postTxnDecoy = { amt, ref, brand ->
                    "تم خصم مبلغ $amt من البطاقة المنتهية برقم 4821 في $brand. مرجع $ref."
                }
            )
            AppLanguage.IT -> LangTemplates(
                codeBeforeTimer = { code, brand, _, timer, amt, ref ->
                    "Il tuo codice di verifica per $brand (Ordine $ref, importo EUR $amt) è: $code. $timer."
                },
                timerPhrases = listOf(
                    "Valido per %d minuti" to (4 * 60_000L to 6 * 60_000L),
                    "Valido %d minuti" to (4 * 60_000L to 6 * 60_000L),
                    "Valido per %d secondi" to (110_000L to 130_000L)
                ),
                htmlPrompt = { code, brand -> "<div>$brand codice di sicurezza:&nbsp;<b>$code</b></div>" },
                reversePrompt = { code, _ -> "$code è il tuo codice di verifica. Non condividerlo." },
                disclaimerPrefix = "Avviso di sicurezza: non condividere mai questo codice. ",
                postTxnDecoy = { amt, ref, _ ->
                    "Stato transazione: eseguita. Importo EUR $amt. Riferimento $ref."
                }
            )
            AppLanguage.ID -> LangTemplates(
                codeBeforeTimer = { code, brand, _, timer, amt, ref ->
                    "Kode verifikasi $brand Anda (Ref #$ref, Jumlah Rp $amt) adalah $code. $timer."
                },
                timerPhrases = listOf(
                    "Berlaku selama %d menit" to (4 * 60_000L to 6 * 60_000L),
                    "Berlaku %d menit" to (4 * 60_000L to 6 * 60_000L),
                    "Berlaku %d detik" to (110_000L to 130_000L)
                ),
                htmlPrompt = { code, brand -> "<div>$brand kode OTP:&nbsp;<b>$code</b></div>" },
                reversePrompt = { code, _ -> "$code adalah kode verifikasi Anda. Jangan bagikan." },
                disclaimerPrefix = "Waspada penipuan: Pihak kami tidak pernah meminta kode rahasia Anda. ",
                postTxnDecoy = { amt, ref, _ ->
                    "Pembayaran jumlah Rp $amt berhasil. Referensi transaksi $ref."
                }
            )
            AppLanguage.TR -> LangTemplates(
                codeBeforeTimer = { code, brand, _, timer, amt, ref ->
                    "$brand doğrulama kodunuz (Sipariş #$ref, Tutar $amt TL): $code. $timer."
                },
                timerPhrases = listOf(
                    "%d dakika içinde geçerlidir" to (4 * 60_000L to 6 * 60_000L),
                    "%d dakika geçerlidir" to (4 * 60_000L to 6 * 60_000L),
                    "%d saniye geçerlidir" to (110_000L to 130_000L)
                ),
                htmlPrompt = { code, brand -> "<div>$brand onay kodunuz:&nbsp;<b>$code</b></div>" },
                reversePrompt = { code, _ -> "$code doğrulama kodunuzdur. Kimseyle paylaşmayın." },
                disclaimerPrefix = "Güvenlik uyarısı: Şifrenizi kimseyle paylaşmayınız. ",
                postTxnDecoy = { amt, ref, _ ->
                    "Kartınızdan $amt TL tutar harcandı. Sipariş $ref tamamlandı."
                }
            )
            AppLanguage.KO -> LangTemplates(
                codeBeforeTimer = { code, brand, _, timer, amt, ref ->
                    "[$brand] 본인확인 인증번호는 [$code] 입니다 (주문번호 $ref, 금액 $amt). $timer."
                },
                timerPhrases = listOf(
                    "%d분간 유효" to (4 * 60_000L to 6 * 60_000L),
                    "%d분 이내 입력" to (4 * 60_000L to 6 * 60_000L),
                    "%d초 이내" to (110_000L to 130_000L)
                ),
                htmlPrompt = { code, brand -> "<div>$brand 보안코드:&nbsp;<b>$code</b></div>" },
                reversePrompt = { code, _ -> "$code 이 인증번호입니다. 타인 노출 금지." },
                disclaimerPrefix = "주의: 인증번호를 타인에게 알려주지 마세요. ",
                postTxnDecoy = { amt, ref, brand ->
                    "결제알림: $brand ${amt}원 승인완료 (참조번호 $ref)."
                }
            )
            AppLanguage.BN -> LangTemplates(
                codeBeforeTimer = { code, brand, _, timer, amt, ref ->
                    "$brand যাচাইকরণ কোড (অর্ডার $ref, টাকা $amt) হল: $code। $timer।"
                },
                timerPhrases = listOf(
                    "%d মিনিটের জন্য বৈধ" to (4 * 60_000L to 6 * 60_000L),
                    "%d মিনিট বৈধ" to (4 * 60_000L to 6 * 60_000L),
                    "%d সেকেন্ডের মধ্যে" to (110_000L to 130_000L)
                ),
                htmlPrompt = { code, brand -> "<div>$brand ওটিপি:&nbsp;<b>${toIndicDigits(code, '০')}</b></div>" },
                reversePrompt = { code, _ -> "$code আপনার যাচাইকরণ কোড। কারো সাথে শেয়ার করবেন না।" },
                disclaimerPrefix = "সতর্কতা: আপনার গোপন ওটিপি কখনোই শেয়ার করবেন না। ",
                postTxnDecoy = { amt, ref, brand ->
                    "$brand লেনদেন সফল হয়েছে। পরিমাণ $amt টাকা, রেফারেন্স $ref।"
                }
            )
            AppLanguage.MR -> LangTemplates(
                codeBeforeTimer = { code, brand, _, timer, amt, ref ->
                    "$brand साठी तुमचा पडताळणी कोड (संदर्भ $ref, रक्कम ₹$amt) आहे: $code. $timer."
                },
                timerPhrases = listOf(
                    "%d मिनिटांसाठी वैध" to (4 * 60_000L to 6 * 60_000L),
                    "%d मिनिटे वैध आहे" to (4 * 60_000L to 6 * 60_000L),
                    "%d सेकंद वैध" to (110_000L to 130_000L)
                ),
                htmlPrompt = { code, brand -> "<div>$brand ओटीपी:&nbsp;<b>${toIndicDigits(code, '०')}</b></div>" },
                reversePrompt = { code, _ -> "$code हा तुमचा पडताळणी कोड आहे. शेअर करू नका." },
                disclaimerPrefix = "सूचना: कधीही तुमचा ओटीपी शेअर करू नका. ",
                postTxnDecoy = { amt, ref, _ ->
                    "खात्यातून ₹$amt व्यवहार यशस्वी. संदर्भ क्रमांक $ref."
                }
            )
            AppLanguage.TE -> LangTemplates(
                codeBeforeTimer = { code, brand, _, timer, amt, ref ->
                    "$brand కోసం మీ ధృవీకరణ కోడ్ (ఆర్డర్ $ref, ₹$amt): $code. $timer."
                },
                timerPhrases = listOf(
                    "%d నిమిషాలు చెల్లుబాటు" to (4 * 60_000L to 6 * 60_000L),
                    "%d నిమిషాల లోపు" to (4 * 60_000L to 6 * 60_000L),
                    "%d సెకన్లు" to (110_000L to 130_000L)
                ),
                htmlPrompt = { code, brand -> "<div>$brand ఓటీపీ:&nbsp;<b>${toIndicDigits(code, '౦')}</b></div>" },
                reversePrompt = { code, _ -> "$code మీ ధృవీకరణ కోడ్. ఇతరులతో పంచుకోవద్దు." },
                disclaimerPrefix = "భద్రతా సూచన: మీ ఓటీపీ ఎవరితోనూ పంచుకోవద్దు. ",
                postTxnDecoy = { amt, ref, _ ->
                    "లావాదేవీ విజయవంతం ₹$amt. రిఫరెన్స్ $ref."
                }
            )
            AppLanguage.TA -> LangTemplates(
                codeBeforeTimer = { code, brand, _, timer, amt, ref ->
                    "$brand சரிபார்ப்புக் குறியீடு (ஆர்டர் $ref, ₹$amt): $code ஆகும். $timer."
                },
                timerPhrases = listOf(
                    "%d நிமிடங்களுக்கு செல்லுபடியாகும்" to (4 * 60_000L to 6 * 60_000L),
                    "%d நிமிடம் செல்லுபடியாகும்" to (4 * 60_000L to 6 * 60_000L),
                    "%d வினாடிகள்" to (110_000L to 130_000L)
                ),
                htmlPrompt = { code, brand -> "<div>$brand ஓடிபி:&nbsp;<b>${toIndicDigits(code, '௦')}</b></div>" },
                reversePrompt = { code, _ -> "$code உங்கள் சரிபார்ப்புக் குறியீடு. பகிர வேண்டாம்." },
                disclaimerPrefix = "எச்சரிக்கை: உங்கள் ஓடிபியை யாருடனும் பகிராதீர்கள். ",
                postTxnDecoy = { amt, ref, _ ->
                    "பரிவர்த்தனை வெற்றி ₹$amt. குறிப்பு எண் $ref."
                }
            )
            AppLanguage.GU -> LangTemplates(
                codeBeforeTimer = { code, brand, _, timer, amt, ref ->
                    "$brand માટે તમારો ચકાસણી કોડ (ઓર્ડર $ref, ₹$amt) છે: $code. $timer."
                },
                timerPhrases = listOf(
                    "%d મિનિટ માટે માન્ય" to (4 * 60_000L to 6 * 60_000L),
                    "%d મિનિટમાં સમાપ્ત" to (4 * 60_000L to 6 * 60_000L),
                    "%d સેકંડ" to (110_000L to 130_000L)
                ),
                htmlPrompt = { code, brand -> "<div>$brand ઓટીપી:&nbsp;<b>${toIndicDigits(code, '૦')}</b></div>" },
                reversePrompt = { code, _ -> "$code તમારો ચકાસણી કોડ છે. શેર કરશો નહીં." },
                disclaimerPrefix = "સુરક્ષા સૂચના: તમારો ઓટીપી ક્યારેય શેર કરશો નહીં. ",
                postTxnDecoy = { amt, ref, _ ->
                    "વ્યવહાર સફળ ₹$amt. સંદર્ભ નંબર $ref."
                }
            )
        }
    }

    @Test
    fun run30001AdversarialMultilingualBenchmark() {
        val rng = Random(20261230L)
        val cases = ArrayList<BenchCase>(30001)
        val brands = listOf("Amazon", "Flipkart", "HDFC Bank", "Battle.net", "Steam", "ICICI", "GitHub", "Uber", "Paytm", "Airtel")
        val langs = AppLanguage.entries

        // 30,000 / 19 = 1,579 cases per language -> 1,579 * 19 = 30,001 cases!
        for (lang in langs) {
            val tpl = templatesFor(lang)
            for (i in 0 until 1579) {
                val brand = brands[i % brands.size]
                val amt = "${1200 + rng.nextInt(8500)}.00"
                val ref = "${7000000 + rng.nextInt(8999999)}"
                val variant = i % 10

                when (variant) {
                    // 0, 1: Tricky multi-number SMS/Email with explicit timer + amount + masked card + order ID + helpline
                    0, 1 -> {
                        val otp = if (variant == 0) randDigits(rng, 6) else randDigits(rng, 4)
                        val tEntry = tpl.timerPhrases[i % tpl.timerPhrases.size]
                        val isSec = tEntry.second.second <= 150_000L
                        val tVal = if (isSec) 120 else 5
                        val timerStr = tEntry.first.replace("%d", tVal.toString())
                        val body = tpl.codeBeforeTimer(otp, brand, tVal, timerStr, amt, ref)
                        cases.add(BenchCase(lang, "$brand Alert", body, null, otp, tEntry.second.first, tEntry.second.second, "POS_TIMER_MULTIDECOY"))
                    }
                    // 2: HTML entity & tag-wrapped OTP (Gmail bodyHtml style with &nbsp; and bold tags)
                    2 -> {
                        val otp = randDigits(rng, 6)
                        val html = tpl.htmlPrompt(otp, brand)
                        cases.add(BenchCase(lang, "$brand Notice", null, html, otp, null, null, "POS_HTML_ENTITY"))
                    }
                    // 3: Reverse-order + disclaimer sentence present
                    3 -> {
                        val otp = randDigits(rng, if (i % 2 == 0) 6 else 5)
                        val body = tpl.disclaimerPrefix + tpl.reversePrompt(otp, brand)
                        cases.add(BenchCase(lang, "$brand", body, null, otp, null, null, "POS_REVERSE_DISCLAIMER"))
                    }
                    // 4: Chunked / Spaced / Alphanumeric / WebOTP / Battle.net dot-containing format
                    4 -> {
                        val sub = i % 4
                        when (sub) {
                            0 -> {
                                val otp = randDigits(rng, 6)
                                val spaced = "${otp.substring(0, 3)} ${otp.substring(3)}"
                                val body = tpl.codeBeforeTimer(spaced, brand, 5, tpl.timerPhrases[0].first.replace("%d", "5"), amt, ref)
                                cases.add(BenchCase(lang, "$brand", body, null, otp, 4 * 60_000L, 6 * 60_000L, "POS_SPACED"))
                            }
                            1 -> {
                                val otp = randAlnumOtp(rng)
                                val body = "$brand account security code:\n$otp\n\nOrder ID: $ref"
                                cases.add(BenchCase(lang, "Account Verification", body, null, otp, null, null, "POS_ALNUM_MULTILINE"))
                            }
                            2 -> {
                                val otp = randDigits(rng, 6)
                                val body = "Your $brand login code is:\n$otp\n@login.${brand.lowercase().replace(".", "")}.com #$otp"
                                cases.add(BenchCase(lang, "$brand", body, null, otp, null, null, "POS_WEBOTP"))
                            }
                            else -> {
                                val otp = randDigits(rng, 6)
                                val dashed = "${otp.substring(0, 3)}-${otp.substring(3)}"
                                cases.add(BenchCase(lang, "$brand", "G-$otp / $brand PIN: $dashed", null, otp, null, null, "POS_DASHED"))
                            }
                        }
                    }
                    // 5: DECOY — IARC Content Rating Notice mentioning "OTP Sync" + UUID!
                    5 -> {
                        val hexSeg = "${1000 + rng.nextInt(8999)}"
                        val uuid = "a1d8ea55-c4ab-$hexSeg-8f80-3fe59d5373ff"
                        val body = "IARC Content Ratings\nIARC Live Rating Notice: OTP Sync\nGlobal Rating ID: $uuid\nProduct Title: OTP Sync\nCompany: OpenSourceBhaiya\nStorefront: Google Play\nRating Date: Tuesday, December 29, 2026\n5. If subsequent changes..."
                        cases.add(BenchCase(lang, "IARC Live Rating Notice: OTP Sync", body, null, null, null, null, "DECOY_IARC_UUID"))
                    }
                    // 6: DECOY — Google Play Console App Rejected / Policy email mentioning "OTP Sync" + 10-digit ID!
                    6 -> {
                        val caseId = "121${8000000 + rng.nextInt(1999999)}"
                        val body = "Google Play Console\nApp rejected: OTP Sync (com.opensourcebhaiya.otpsync)\nApp Status: Rejected\nIssue details: Policy status\nReference $caseId\nDeveloper ID: ${4000000000L + rng.nextInt(99999999)}\nPlease submit an appeal."
                        cases.add(BenchCase(lang, "App rejected", body, null, null, null, null, "DECOY_PLAY_REJECTED"))
                    }
                    // 7: DECOY — Post-transaction bank/commerce alert in target language
                    7 -> {
                        val body = tpl.postTxnDecoy(amt, ref, brand)
                        cases.add(BenchCase(lang, "$brand Alert", body, null, null, null, null, "DECOY_POST_TXN"))
                    }
                    // 8: DECOY — Disclaimers, ISO dates, URLs, Chrome Media Notification, Helpline
                    8 -> {
                        val sub = i % 4
                        val body = when (sub) {
                            0 -> "${tpl.disclaimerPrefix}Call helpline 1800-419-5555 or PIN code 803101."
                            1 -> "Dune - HDPlay4u hdplay4u.net | Playback 2026-12-29 | 1080p stream $ref"
                            2 -> "Check https://www.opensourcebhaiya.com/apps/482910?build=20261229#992817"
                            else -> "Screenshot_2026-12-29-154721.png (4820 KB) saved successfully."
                        }
                        cases.add(BenchCase(lang, "Notification", body, null, null, null, null, "DECOY_SYSTEM_MEDIA_URL"))
                    }
                    // 9: Tricky vertical/newline or bracketed OTP with timer
                    else -> {
                        val otp = randDigits(rng, 6)
                        val vertical = otp.toCharArray().joinToString("\n")
                        val tEntry = tpl.timerPhrases[0]
                        val timerStr = tEntry.first.replace("%d", "5")
                        val body = "${tpl.reversePrompt("[$otp]", brand)} $timerStr"
                        val altBody = if (i % 2 == 0) body else "Verification code:\n$vertical\n$timerStr"
                        cases.add(BenchCase(lang, "$brand", altBody, null, otp, 4 * 60_000L, 6 * 60_000L, "POS_BRACKET_VERTICAL"))
                    }
                }
            }
        }

        var passed = 0
        var failed = 0
        var timerChecked = 0
        var timerPassed = 0
        val failureSamples = ArrayList<String>(25)
        val failedByLangAndCat = LinkedHashMap<String, Int>()

        val startNs = System.nanoTime()
        for ((idx, tc) in cases.withIndex()) {
            val now = System.currentTimeMillis()
            val res = OtpExtractor.extractOtp(null, tc.subject, tc.body, tc.html, now)
            val codeOk = if (tc.expectedCode == null) res == null else res?.code == tc.expectedCode
            var timerOk = true
            if (codeOk && tc.expectedTimerMinMs != null && tc.expectedTimerMaxMs != null) {
                timerChecked++
                val exp = res?.expiresAt
                val diff = if (exp != null) exp - now else -1L
                timerOk = diff in tc.expectedTimerMinMs..tc.expectedTimerMaxMs
                if (timerOk) timerPassed++
            }
            if (codeOk && timerOk) {
                passed++
            } else {
                failed++
                val key = "${tc.lang.code}:${tc.category}"
                failedByLangAndCat[key] = (failedByLangAndCat[key] ?: 0) + 1
                if (failureSamples.size < 20) {
                    val expDiff = if (res?.expiresAt != null) res.expiresAt!! - now else null
                    failureSamples.add("#$idx [$key] expected='${tc.expectedCode}' got='${res?.code}' timerMs=$expDiff | body='${(tc.body ?: tc.html)?.replace("\n", "\\n")?.take(120)}'")
                }
            }
        }
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
        println("30K_BENCHMARK total=${cases.size} passed=$passed failed=$failed timerChecked=$timerChecked timerPassed=$timerPassed elapsedMs=$elapsedMs")
        if (failureSamples.isNotEmpty()) {
            println("FAILURE_BREAKDOWN: $failedByLangAndCat")
            failureSamples.forEach { println(it) }
        }
        assertTrue("Expected 0 failures in 30,001-case benchmark, got $failed. Breakdown: $failedByLangAndCat", failed == 0)
    }
}
