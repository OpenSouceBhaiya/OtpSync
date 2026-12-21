package com.opensourcebhaiya.otpsync.data

import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

/**
 * Exhaustive 5,700-case multilingual OTP & expiry extraction verification suite:
 * 19 supported languages x 300 ultra-advanced scenarios per language = 5,700 test vectors.
 */
class Comprehensive5700MultilingualOtpTest {

    data class LangPack(
        val code: String,
        val services: List<String>,
        val otpTemplates: List<(String, String, String, String, String) -> String>,
        val expirySec30: String,
        val expirySec45: String,
        val expiryMin2: String,
        val expiryMin5: String,
        val expiryMin10: String,
        val expiryHour1: String,
        val expiryNoFalseMonths: String,
        val digitConverter: (String) -> String,
        val negativeTemplates: List<(String, String, String) -> String>
    )

    data class Vector(
        val lang: String,
        val category: String,
        val subject: String?,
        val body: String,
        val html: String?,
        val expectedCode: String?,
        val expectedExpiryDeltaMs: Long?
    )

    private fun toIndicDigits(s: String, zeroChar: Char): String {
        val sb = StringBuilder(s.length)
        for (ch in s) {
            if (ch in '0'..'9') sb.append((zeroChar.code + (ch - '0')).toChar()) else sb.append(ch)
        }
        return sb.toString()
    }

    private fun toFullWidthDigits(s: String): String {
        val sb = StringBuilder(s.length)
        for (ch in s) {
            if (ch in '0'..'9') sb.append(('０'.code + (ch - '0')).toChar()) else sb.append(ch)
        }
        return sb.toString()
    }

    private val packs: List<LangPack> = listOf(
        LangPack(
            code = "en",
            services = listOf("Battle.net", "Chase Bank", "Microsoft", "PayPal", "Amazon", "GitHub", "Stripe", "Coinbase", "Apple ID", "Google"),
            otpTemplates = listOf(
                { svc, otp, amt, ref, phone -> "$svc: Your verification code is $otp for order $amt. Ref: $ref. Call $phone if unauthorized." },
                { svc, otp, amt, ref, phone -> "Here's your security code:\n$otp\nRequest ID $ref for $svc ($amt). Helpline $phone." },
                { svc, otp, amt, ref, phone -> "$otp is your $svc one-time passcode. Payment Ref $ref ($amt). Support: $phone." },
                { svc, otp, amt, ref, phone -> "$svc Account Verification\nUse code $otp to sign in ($ref, $amt). Call $phone for help." }
            ),
            expirySec30 = "Expires in 30 seconds.",
            expirySec45 = "Valid for 45 sec.",
            expiryMin2 = "Code expires in 2 minutes.",
            expiryMin5 = "Valid for 5 mins.",
            expiryMin10 = "Note: The code will expire in 10 minutes.",
            expiryHour1 = "Valid for 1 hour.",
            expiryNoFalseMonths = "Membership offer valid for 3 months.",
            digitConverter = { it },
            negativeTemplates = listOf(
                { svc, amt, ref -> "$svc Alert: Amount $amt debited via Ref No. $ref. Clear Balance: $amt. Call 1-800-935-9935." },
                { svc, amt, ref -> "$svc Receipt: Payment of $amt completed for Invoice #$ref. Never share OTP or PIN. Toll free 1800-103-4786." },
                { svc, amt, ref -> "$svc Order #$ref shipped today! Track ID 992019. Total billed $amt. Coupon PROMO25 saved $10." }
            )
        ),
        LangPack(
            code = "hi",
            services = listOf("एसबीआई", "एचडीएफसी", "पेटीएम", "फ्लिपकार्ट", "ज़ोमैटो", "स्विगी", "यूपीआई", "ईपीएफओ", "आधार", "अमेज़न"),
            otpTemplates = listOf(
                { svc, otp, amt, ref, phone -> "$svc: आपका ओटीपी $otp है। राशि $amt, संदर्भ $ref। सहायता: $phone।" },
                { svc, otp, amt, ref, phone -> "$svc के लिए सत्यापन कोड $otp है। ऑर्डर #$ref ($amt)। किसी से साझा न करें। हेल्पलाइन $phone।" },
                { svc, otp, amt, ref, phone -> "$svc सुरक्षा कोड: $otp\nलेनदेन $ref ($amt)। संपर्क: $phone।" },
                { svc, otp, amt, ref, phone -> "वन टाइम पासवर्ड $otp उपयोग करें ($svc, #$ref, $amt)। कस्टमर केयर $phone।" }
            ),
            expirySec30 = "30 सेकंड के लिए वैध।",
            expirySec45 = "45 सेकंड में समाप्त।",
            expiryMin2 = "2 मिनट तक वैध।",
            expiryMin5 = "5 मिनट के लिए मान्य।",
            expiryMin10 = "केवल अगले 10 मिनट।",
            expiryHour1 = "1 घंटे तक वैध।",
            expiryNoFalseMonths = "ऑफर 3 महीने के लिए वैध है।",
            digitConverter = { toIndicDigits(it, '\u0966') },
            negativeTemplates = listOf(
                { svc, amt, ref -> "$svc सूचना: खाते में $amt जमा किए गए। संदर्भ संख्या $ref। हेल्पलाइन 1800-112-211।" },
                { svc, amt, ref -> "$svc बिल रसीद: $amt का भुगतान सफल। ऑर्डर #$ref। कभी भी ओटीपी साझा न करें।" },
                { svc, amt, ref -> "$svc डिलीवरी अपडेट: पैकेज #$ref भेज दिया गया। राशि $amt। टोल फ्री 1800-180-1290।" }
            )
        ),
        LangPack(
            code = "es",
            services = listOf("BBVA", "Santander", "MercadoLibre", "Uber", "Netflix", "Amazon", "Apple", "PayPal", "Cabify", "Rappi"),
            otpTemplates = listOf(
                { svc, otp, amt, ref, phone -> "$svc: Tu código de verificación es $otp para compra de $amt (Ref $ref). Ayuda: $phone." },
                { svc, otp, amt, ref, phone -> "Usa el código $otp para confirmar tu acceso a $svc ($amt, #$ref). Soporte $phone." },
                { svc, otp, amt, ref, phone -> "$svc clave de seguridad: $otp\nOperación $ref ($amt). Atención $phone." },
                { svc, otp, amt, ref, phone -> "Código de acceso $svc: $otp. Cargo $amt, Ref #$ref. Llame al $phone." }
            ),
            expirySec30 = "Expira en 30 segundos.",
            expirySec45 = "Válido por 45 segundos.",
            expiryMin2 = "Caduca en 2 minutos.",
            expiryMin5 = "Válido durante 5 minutos.",
            expiryMin10 = "Válido por 10 min.",
            expiryHour1 = "Expira en 1 hora.",
            expiryNoFalseMonths = "Garantía válida por 3 meses.",
            digitConverter = { it },
            negativeTemplates = listOf(
                { svc, amt, ref -> "$svc Aviso: Se debitó $amt en tu cuenta. Ref: $ref. Centro de ayuda: 900-102-839." },
                { svc, amt, ref -> "$svc Recibo: Pago de $amt realizado con éxito. Factura #$ref. Nunca comparta su PIN." },
                { svc, amt, ref -> "$svc Pedido #$ref entregado hoy. Importe total $amt. Teléfono 800-221-9090." }
            )
        ),
        LangPack(
            code = "fr",
            services = listOf("BNP Paribas", "Société Générale", "Crédit Agricole", "Orange", "Doctolib", "SNCF", "Amazon", "Apple", "PayPal", "Uber"),
            otpTemplates = listOf(
                { svc, otp, amt, ref, phone -> "$svc : votre code de vérification est $otp pour $amt (Réf $ref). Assistance : $phone." },
                { svc, otp, amt, ref, phone -> "Utilisez le code $otp pour valider votre paiement $svc de $amt (#$ref). Tél : $phone." },
                { svc, otp, amt, ref, phone -> "$svc code de sécurité : $otp\nDossier $ref ($amt). Support $phone." },
                { svc, otp, amt, ref, phone -> "Votre mot de passe temporaire est : $otp ($svc, $amt, Réf $ref). Aide $phone." }
            ),
            expirySec30 = "Expire dans 30 secondes.",
            expirySec45 = "Valable pendant 45 secondes.",
            expiryMin2 = "Expire dans 2 minutes.",
            expiryMin5 = "Valable 5 minutes.",
            expiryMin10 = "Valable pendant 10 min.",
            expiryHour1 = "Expire dans 1 heure.",
            expiryNoFalseMonths = "Offre valable pendant 3 mois.",
            digitConverter = { it },
            negativeTemplates = listOf(
                { svc, amt, ref -> "$svc Info : Prélèvement de $amt confirmé. Référence $ref. Service client 0800-102-201." },
                { svc, amt, ref -> "$svc Facture #$ref réglée ($amt). Ne partagez jamais votre code confidentiel." },
                { svc, amt, ref -> "$svc Commande #$ref expédiée. Total payé $amt. Assistance 3639." }
            )
        ),
        LangPack(
            code = "de",
            services = listOf("Sparkasse", "Deutsche Bank", "N26", "Commerzbank", "DHL", "PayPal", "Amazon", "Zalando", "Apple", "ING"),
            otpTemplates = listOf(
                { svc, otp, amt, ref, phone -> "$svc: Ihr Bestätigungscode lautet $otp für Betrag $amt (Ref: $ref). Hilfe: $phone." },
                { svc, otp, amt, ref, phone -> "Verwenden Sie den Code $otp für $svc Zahlung $amt (#$ref). Hotline: $phone." },
                { svc, otp, amt, ref, phone -> "$svc Sicherheitscode: $otp\nVorgang $ref ($amt). Kundenservice $phone." },
                { svc, otp, amt, ref, phone -> "Ihr Einmalpasswort ist $otp für $svc ($amt, Ref $ref). Tel: $phone." }
            ),
            expirySec30 = "Gültig für 30 Sekunden.",
            expirySec45 = "Läuft ab in 45 Sek.",
            expiryMin2 = "Läuft ab in 2 Minuten.",
            expiryMin5 = "Gültig für 5 Minuten.",
            expiryMin10 = "10 min gültig.",
            expiryHour1 = "Gültig für 1 Stunde.",
            expiryNoFalseMonths = "Aktion gültig für 3 Monate.",
            digitConverter = { it },
            negativeTemplates = listOf(
                { svc, amt, ref -> "$svc Umsatz: $amt abgebucht. Referenz $ref. Kontostand aktualisiert. Hotline 0800-182-1920." },
                { svc, amt, ref -> "$svc Rechnung #$ref bezahlt ($amt). Geben Sie niemals Ihre TAN weiter." },
                { svc, amt, ref -> "$svc Paket #$ref wurde zugestellt. Warenwert $amt. Info 0180-500-201." }
            )
        ),
        LangPack(
            code = "pt",
            services = listOf("Nubank", "Itaú", "Bradesco", "Banco do Brasil", "MercadoLivre", "iFood", "Uber", "Amazon", "PayPal", "PicPay"),
            otpTemplates = listOf(
                { svc, otp, amt, ref, phone -> "$svc: Seu código de verificação é $otp para transação de $amt (Ref $ref). SAC: $phone." },
                { svc, otp, amt, ref, phone -> "Use o código $otp para confirmar seu login no $svc ($amt, #$ref). Suporte $phone." },
                { svc, otp, amt, ref, phone -> "$svc chave de segurança: $otp\nProtocolo $ref ($amt). Ajuda $phone." },
                { svc, otp, amt, ref, phone -> "Código de acesso $svc: $otp. Valor $amt, Pedido #$ref. Ligue $phone." }
            ),
            expirySec30 = "Expira em 30 segundos.",
            expirySec45 = "Válido por 45 segundos.",
            expiryMin2 = "Expira em 2 minutos.",
            expiryMin5 = "Válido por 5 minutos.",
            expiryMin10 = "Válido durante 10 min.",
            expiryHour1 = "Expira em 1 hora.",
            expiryNoFalseMonths = "Benefício válido por 3 meses.",
            digitConverter = { it },
            negativeTemplates = listOf(
                { svc, amt, ref -> "$svc Alerta: Compra aprovada no valor de $amt. Ref $ref. Central 0800-722-1920." },
                { svc, amt, ref -> "$svc Comprovante: PIX de $amt enviado com sucesso (#$ref). Nunca compartilhe sua senha." },
                { svc, amt, ref -> "$svc Entrega #$ref concluída. Total $amt. Atendimento 4004-0001." }
            )
        ),
        LangPack(
            code = "ru",
            services = listOf("Сбер", "Т-Банк", "Альфа-Банк", "ВТБ", "Ozon", "Wildberries", "Яндекс", "Госуслуги", "МТС", "Telegram"),
            otpTemplates = listOf(
                { svc, otp, amt, ref, phone -> "$svc: Код подтверждения: $otp для операции на $amt (№$ref). Поддержка: $phone." },
                { svc, otp, amt, ref, phone -> "Используйте код проверки $otp для входа в $svc ($amt, $ref). Тел: $phone." },
                { svc, otp, amt, ref, phone -> "$svc одноразовый код: $otp\nЗаказ $ref на сумму $amt. Помощь $phone." },
                { svc, otp, amt, ref, phone -> "Код $otp для подтверждения входа $svc ($amt, №$ref). Служба $phone." }
            ),
            expirySec30 = "Истекает через 30 секунд.",
            expirySec45 = "Действителен 45 сек.",
            expiryMin2 = "Истекает через 2 минуты.",
            expiryMin5 = "Действителен в течение 5 минут.",
            expiryMin10 = "Действителен 10 мин.",
            expiryHour1 = "Истекает через 1 час.",
            expiryNoFalseMonths = "Срок действия акции 3 месяца.",
            digitConverter = { it },
            negativeTemplates = listOf(
                { svc, amt, ref -> "$svc: Списание $amt выполнено успешно. Операция #$ref. Баланс пополнен. Тел 8-800-555-5550." },
                { svc, amt, ref -> "$svc Чек: Оплата счета #$ref на $amt завершена. Никому не сообщайте код и ПИН." },
                { svc, amt, ref -> "$svc Доставка заказа #$ref оформлена. Стоимость $amt. Контакт 8-800-234-2400." }
            )
        ),
        LangPack(
            code = "ja",
            services = listOf("楽天", "Amazon", "PayPay", "LINE", "メルカリ", "三井住友銀行", "Apple", "ソニー", "Nintendo", "ドコモ"),
            otpTemplates = listOf(
                { svc, otp, amt, ref, phone -> "【$svc】認証コード：$otp（ご利用金額 $amt、受付番号 $ref）。お問合せ：$phone。" },
                { svc, otp, amt, ref, phone -> "$svc 確認コードは $otp です。決済 $amt（番号 $ref）。サポート $phone。" },
                { svc, otp, amt, ref, phone -> "$svc セキュリティコード：$otp\n取引 $ref（$amt）。連絡先 $phone。" },
                { svc, otp, amt, ref, phone -> "ワンタイムパスワード：$otp（$svc、$amt、注文#$ref）。電話 $phone。" }
            ),
            expirySec30 = "30秒間有効。",
            expirySec45 = "45秒有効。",
            expiryMin2 = "2分間有効。",
            expiryMin5 = "5分以内有効。",
            expiryMin10 = "10分間有効。",
            expiryHour1 = "1時間有効。",
            expiryNoFalseMonths = "キャンペーンは3ヶ月間有効です。",
            digitConverter = { toFullWidthDigits(it) },
            negativeTemplates = listOf(
                { svc, amt, ref -> "【$svc】ご利用のお知らせ：金額 $amt、伝票番号 $ref。窓口 0120-555-910。" },
                { svc, amt, ref -> "$svc 領収書：注文 #$ref のお支払い $amt が完了しました。暗証番号は共有しないでください。" },
                { svc, amt, ref -> "$svc 配送通知：荷物 #$ref を発送しました（合計 $amt）。ヘルプ 0120-888-200。" }
            )
        ),
        LangPack(
            code = "zh",
            services = listOf("支付宝", "微信支付", "淘宝", "京东", "美团", "中国银行", "招商银行", "Apple", "携程", "抖音"),
            otpTemplates = listOf(
                { svc, otp, amt, ref, phone -> "【$svc】验证码：$otp，用于支付$amt（单号$ref）。客服热线$phone。" },
                { svc, otp, amt, ref, phone -> "$svc 安全码是$otp，订单${ref}金额$amt，切勿泄露。咨询$phone。" },
                { svc, otp, amt, ref, phone -> "$svc 动态密码：$otp\n流水号$ref（$amt）。帮助电话$phone。" },
                { svc, otp, amt, ref, phone -> "【$svc】您的确认码为$otp（交易$ref，$amt）。请勿告知他人，$phone。" }
            ),
            expirySec30 = "30秒内有效。",
            expirySec45 = "45秒钟有效。",
            expiryMin2 = "2分钟内有效。",
            expiryMin5 = "5分钟有效。",
            expiryMin10 = "10分钟内有效。",
            expiryHour1 = "1小时有效。",
            expiryNoFalseMonths = "会员权益3个月内有效。",
            digitConverter = { toFullWidthDigits(it) },
            negativeTemplates = listOf(
                { svc, amt, ref -> "【$svc】消费提醒：支出$amt，交易流水号$ref。客服热线95533或400-800-9555。" },
                { svc, amt, ref -> "$svc 电子回单：订单#${ref}已成功扣款$amt。请勿向任何人提供验证码与密码。" },
                { svc, amt, ref -> "$svc 物流通知：包裹#${ref}已揽收，商品金额$amt。官方电话95338。" }
            )
        ),
        LangPack(
            code = "ar",
            services = listOf("الراجحي", "الأهلي", "stc pay", "أمازون", "أوبر", "طلبات", "أبل", "باي بال", "مايكروسوفت", "جوجل"),
            otpTemplates = listOf(
                { svc, otp, amt, ref, phone -> "$svc: رمز التحقق هو $otp لعملية بقيمة $amt مرجع $ref. المساعدة: $phone." },
                { svc, otp, amt, ref, phone -> "استخدم رمز الأمان $otp للدخول إلى $svc ($amt - $ref). الدعم: $phone." },
                { svc, otp, amt, ref, phone -> "$svc كود التأكيد: $otp\nطلب رقم $ref ($amt). اتصل بـ $phone." },
                { svc, otp, amt, ref, phone -> "رمز الدخول لـ $svc هو: $otp لمبلغ $amt مرجع $ref. هاتف $phone." }
            ),
            expirySec30 = "ينتهي خلال 30 ثانية.",
            expirySec45 = "صالح لمدة 45 ثانية.",
            expiryMin2 = "صالح لمدة دقيقتين.",
            expiryMin5 = "صالح لمدة 5 دقائق.",
            expiryMin10 = "ينتهي خلال 10 دقائق.",
            expiryHour1 = "صالح لمدة 1 ساعة.",
            expiryNoFalseMonths = "العرض صالح لمدة 3 أشهر.",
            digitConverter = { toIndicDigits(it, '\u0660') },
            negativeTemplates = listOf(
                { svc, amt, ref -> "$svc إشعار: تم خصم مبلغ $amt رقم المرجع $ref. للشكاوى اتصل على 800-124-8880." },
                { svc, amt, ref -> "$svc إيصال الدفع: اكتملت عملية $amt للفاتورة #$ref. لا تشارك رمزك السري." },
                { svc, amt, ref -> "$svc شحنة #$ref في الطريق إليك بقيمة $amt. خدمة العملاء 9200-01000." }
            )
        ),
        LangPack(
            code = "it",
            services = listOf("Intesa Sanpaolo", "UniCredit", "Poste Italiane", "Fineco", "Amazon", "PayPal", "Apple", "Uber", "Glovo", "Netflix"),
            otpTemplates = listOf(
                { svc, otp, amt, ref, phone -> "$svc: Il tuo codice di verifica è $otp per pagamento di $amt (Rif $ref). Assistenza: $phone." },
                { svc, otp, amt, ref, phone -> "Usa il codice OTP $otp per accedere a $svc ($amt, #$ref). Numero verde $phone." },
                { svc, otp, amt, ref, phone -> "$svc codice di sicurezza: $otp\nPratica $ref ($amt). Info $phone." },
                { svc, otp, amt, ref, phone -> "Codice dispositivo $svc: $otp. Importo $amt, Ordine #$ref. Contatto $phone." }
            ),
            expirySec30 = "Valido per 30 secondi.",
            expirySec45 = "Validità 45 sec.",
            expiryMin2 = "Valido per 2 minuti.",
            expiryMin5 = "Valido per 5 min.",
            expiryMin10 = "Valido 10 minuti.",
            expiryHour1 = "Valido per 1 ore.",
            expiryNoFalseMonths = "Promozione valida per 3 mesi.",
            digitConverter = { it },
            negativeTemplates = listOf(
                { svc, amt, ref -> "$svc Avviso: Addebito di $amt contabilizzato. Rif $ref. Servizio clienti 800-303-303." },
                { svc, amt, ref -> "$svc Ricevuta: Pagamento di $amt completato (#$ref). Non condividere mai i tuoi codici." },
                { svc, amt, ref -> "$svc Spedizione #$ref in consegna. Totale $amt. Supporto 800-120-900." }
            )
        ),
        LangPack(
            code = "id",
            services = listOf("BCA", "Mandiri", "BRI", "Gojek", "Grab", "Shopee", "Tokopedia", "DANA", "OVO", "Traveloka"),
            otpTemplates = listOf(
                { svc, otp, amt, ref, phone -> "$svc: Kode verifikasi Anda adalah $otp untuk transaksi $amt (Ref $ref). Bantuan: $phone." },
                { svc, otp, amt, ref, phone -> "Gunakan $otp untuk masuk ke $svc ($amt, #$ref). Hubungi $phone jika ada kendala." },
                { svc, otp, amt, ref, phone -> "$svc kode keamanan: $otp\nPesanan $ref ($amt). Layanan $phone." },
                { svc, otp, amt, ref, phone -> "Kode OTP $svc adalah: $otp. Nilai $amt, Ref #$ref. Call center $phone." }
            ),
            expirySec30 = "Berlaku selama 30 detik.",
            expirySec45 = "Berlaku 45 detik.",
            expiryMin2 = "Berlaku selama 2 menit.",
            expiryMin5 = "Berlaku untuk 5 menit.",
            expiryMin10 = "10 menit berlaku.",
            expiryHour1 = "Berlaku selama 1 jam.",
            expiryNoFalseMonths = "Promo berlaku selama 3 bulan.",
            digitConverter = { it },
            negativeTemplates = listOf(
                { svc, amt, ref -> "$svc Info: Transaksi sebesar $amt berhasil. Nomor Ref $ref. Hubungi Halo 1500888." },
                { svc, amt, ref -> "$svc Bukti Bayar: Tagihan #$ref senilai $amt lunas. Jangan bagikan PIN atau OTP." },
                { svc, amt, ref -> "$svc Pengiriman #$ref sedang menuju lokasi. Total $amt. Bantuan 1500-200." }
            )
        ),
        LangPack(
            code = "tr",
            services = listOf("Garanti BBVA", "İş Bankası", "Akbank", "Ziraat", "Trendyol", "Hepsiburada", "Getir", "Yemeksepeti", "Turkcell", "Papara"),
            otpTemplates = listOf(
                { svc, otp, amt, ref, phone -> "$svc: Doğrulama kodunuz: $otp. İşlem tutarı $amt (Ref $ref). Destek: $phone." },
                { svc, otp, amt, ref, phone -> "$svc giriş için şifreniz: $otp ($amt, #$ref). Müşteri hizmetleri: $phone." },
                { svc, otp, amt, ref, phone -> "$svc güvenlik kodu: $otp\nSipariş $ref ($amt). Yardım $phone." },
                { svc, otp, amt, ref, phone -> "Onay kodu $svc: $otp. Tutar $amt, Ref #$ref. Çağrı merkezi $phone." }
            ),
            expirySec30 = "30 saniye içinde geçerlidir.",
            expirySec45 = "45 saniye geçerlidir.",
            expiryMin2 = "2 dakika geçerlidir.",
            expiryMin5 = "Geçerlilik süresi 5 dakika.",
            expiryMin10 = "10 dk içinde geçerlidir.",
            expiryHour1 = "1 saat içinde geçerlidir.",
            expiryNoFalseMonths = "Kampanya 3 ay boyunca geçerlidir.",
            digitConverter = { it },
            negativeTemplates = listOf(
                { svc, amt, ref -> "$svc Bilgilendirme: Hesabınızdan $amt harcama yapıldı. Ref $ref. Çağrı Merkezi 444-0-333." },
                { svc, amt, ref -> "$svc Fatura: #$ref nolu $amt tutarındaki ödeme alındı. Şifrenizi kimseyle paylaşmayın." },
                { svc, amt, ref -> "$svc Kargonuz #$ref yola çıktı. Toplam $amt. Destek 0850-222-0724." }
            )
        ),
        LangPack(
            code = "ko",
            services = listOf("카카오", "네이버", "토스", "쿠팡", "배달의민족", "국민은행", "신한은행", "당근", "삼성페이", "코레일"),
            otpTemplates = listOf(
                { svc, otp, amt, ref, phone -> "[$svc] 본인인증번호는 [$otp]입니다. 금액 $amt (주문 $ref). 문의 $phone." },
                { svc, otp, amt, ref, phone -> "$svc 확인 코드: $otp (결제 $amt, 번호 $ref). 고객센터 $phone." },
                { svc, otp, amt, ref, phone -> "[$svc] 인증번호 $otp\n거래 $ref ($amt). 안내 $phone." },
                { svc, otp, amt, ref, phone -> "$svc 로그인 인증 코드 $otp 입니다 ($amt, #$ref). 전화 $phone." }
            ),
            expirySec30 = "30초 이내 유효.",
            expirySec45 = "45초 유효.",
            expiryMin2 = "2분간 유효.",
            expiryMin5 = "5분 이내 유효.",
            expiryMin10 = "10분 동안 유효.",
            expiryHour1 = "1시간 유효.",
            expiryNoFalseMonths = "혜택은 3개월간 유효합니다.",
            digitConverter = { toFullWidthDigits(it) },
            negativeTemplates = listOf(
                { svc, amt, ref -> "[$svc] 결제알림: $amt 승인완료. 승인번호 $ref. 고객센터 1588-9999." },
                { svc, amt, ref -> "$svc 영수증: 주문 #$ref $amt 결제가 완료되었습니다. 인증번호를 타인에게 알리지 마세요." },
                { svc, amt, ref -> "$svc 배송안내: 상품 #$ref 출고완료 ($amt). 문의전화 1544-7000." }
            )
        ),
        LangPack(
            code = "bn",
            services = listOf("বিকাশ", "নগদ", "রকেট", "পাঠাও", "ফুডপান্ডা", "এসবিআই", "এইচডিএফসি", "ফ্লিপকার্ট", "আমাজন", "টেলিগ্রাম"),
            otpTemplates = listOf(
                { svc, otp, amt, ref, phone -> "$svc: আপনার যাচাইকরণ কোড $otp (পরিমাণ $amt, রেফ $ref)। সহায়তা: $phone।" },
                { svc, otp, amt, ref, phone -> "$svc লগইন ওটিপি হলো $otp। অর্ডার #$ref ($amt)। কল করুন $phone।" },
                { svc, otp, amt, ref, phone -> "$svc নিরাপত্তা কোড: $otp\nলেনদেন $ref ($amt)। হেল্পলাইন $phone।" },
                { svc, otp, amt, ref, phone -> "$svc ভেরিফিকেশন পিন $otp ব্যবহার করুন ($amt, রেফ $ref)। নম্বর $phone।" }
            ),
            expirySec30 = "30 সেকেন্ডের মধ্যে বৈধ।",
            expirySec45 = "45 সেকেন্ড বৈধ।",
            expiryMin2 = "2 মিনিট বৈধ।",
            expiryMin5 = "5 মিনিটের জন্য বৈধ।",
            expiryMin10 = "10 মিনিট বৈধ।",
            expiryHour1 = "1 ঘণ্টা বৈধ।",
            expiryNoFalseMonths = "অফারটি 3 মাসের জন্য বৈধ।",
            digitConverter = { toIndicDigits(it, '\u09E6') },
            negativeTemplates = listOf(
                { svc, amt, ref -> "$svc বার্তা: আপনার অ্যাকাউন্ট থেকে $amt খরচ হয়েছে। রেফ $ref। হেল্পলাইন 16247।" },
                { svc, amt, ref -> "$svc রসিদ: ইনভয়েস #$ref এর জন্য $amt পরিশোধ সফল। কখনো পিন বা ওটিপি শেয়ার করবেন না।" },
                { svc, amt, ref -> "$svc ডেলিভারি: অর্ডার #$ref পাঠানো হয়েছে ($amt)। যোগাযোগ 1800-103-0123।" }
            )
        ),
        LangPack(
            code = "mr",
            services = listOf("एसबीआय", "एचडीएफसी", "फोनपे", "गुगल पे", "अमेझॉन", "फ्लिपकार्ट", "स्विगी", "झोमॅटो", "महावितरण", "आयआरसीटीसी"),
            otpTemplates = listOf(
                { svc, otp, amt, ref, phone -> "$svc: तुमचा सत्यापन कोड $otp आहे. रक्कम $amt (संदर्भ $ref). मदत: $phone." },
                { svc, otp, amt, ref, phone -> "$svc पडताळणी ओटीपी $otp आहे. ऑर्डर #$ref ($amt). संपर्क: $phone." },
                { svc, otp, amt, ref, phone -> "$svc सुरक्षा कोड: $otp\nव्यवहार $ref ($amt). हेल्पलाइन $phone." },
                { svc, otp, amt, ref, phone -> "एकवेळचा पासवर्ड $otp वापरा ($svc, $amt, #$ref). क्रमांक $phone." }
            ),
            expirySec30 = "30 सेकंद पर्यंत वैध.",
            expirySec45 = "45 सेकंद वैध आहे.",
            expiryMin2 = "2 मिनिटे वैध.",
            expiryMin5 = "5 मिनिटे साठी वैध.",
            expiryMin10 = "फक्त 10 मिनिटे.",
            expiryHour1 = "1 तास वैध.",
            expiryNoFalseMonths = "ऑफर 3 महिने वैध आहे.",
            digitConverter = { toIndicDigits(it, '\u0966') },
            negativeTemplates = listOf(
                { svc, amt, ref -> "$svc संदेश: खात्यातून $amt डेबिट झाले आहेत. संदर्भ क्र. $ref. टोल फ्री 1800-123-4000." },
                { svc, amt, ref -> "$svc पावती: बिल #$ref साठी $amt भरणा यशस्वी. ओटीपी कोणाशीही शेअर करू नका." },
                { svc, amt, ref -> "$svc डिलिव्हरी: पॅकेज #$ref पाठवले आहे ($amt). मदत 1800-202-6161." }
            )
        ),
        LangPack(
            code = "te",
            services = listOf("ఎస్‌బీఐ", "హెచ్‌డీఎఫ్‌సీ", "ఫోన్‌పే", "అమెజాన్", "ఫ్లిప్‌కార్ట్", "స్విగ్గీ", "జొమాటో", "యూపీఐ", "ఐఆర్‌సీటీసీ", "జియో"),
            otpTemplates = listOf(
                { svc, otp, amt, ref, phone -> "$svc: మీ ధృవీకరణ కోడ్ $otp. మొత్తం $amt (రిఫరెన్స్ $ref). సహాయం: $phone." },
                { svc, otp, amt, ref, phone -> "$svc ఓటీపీ $otp అయింది. ఆర్డర్ #$ref ($amt). కస్టమర్ కేర్ $phone." },
                { svc, otp, amt, ref, phone -> "$svc భద్రతా కోడ్: $otp\nలావాదేవీ $ref ($amt). సంప్రదించండి $phone." },
                { svc, otp, amt, ref, phone -> "వన్ టైమ్ పాస్‌వర్డ్ $otp ఉపయోగించండి ($svc, $amt, #$ref). నంబర్ $phone." }
            ),
            expirySec30 = "30 సెకన్లు వరకు చెల్లుబాటు.",
            expirySec45 = "45 సెకను లోపు చెల్లుబాటు.",
            expiryMin2 = "2 నిమిషాలు చెల్లుబాటు.",
            expiryMin5 = "5 నిమిషాల చెల్లుబాటు.",
            expiryMin10 = "మరో 10 నిమిషాలు.",
            expiryHour1 = "1 గంట చెల్లుబాటు.",
            expiryNoFalseMonths = "ఆఫర్ 3 నెలలు చెల్లుబాటు.",
            digitConverter = { toIndicDigits(it, '\u0C66') },
            negativeTemplates = listOf(
                { svc, amt, ref -> "$svc అలర్ట్: మీ ఖాతా నుండి $amt ఖర్చు చేయబడింది. రిఫరెన్స్ $ref. హెల్ప్‌లైన్ 1800-425-3800." },
                { svc, amt, ref -> "$svc రసీదు: ఇన్‌వాయిస్ #$ref కి $amt చెల్లింపు పూర్తయింది. ఓటీపీ ఎవరికీ చెప్పకండి." },
                { svc, amt, ref -> "$svc డెలివరీ: ఆర్డర్ #$ref పంపబడింది ($amt). సహాయ కేంద్రం 1800-1080." }
            )
        ),
        LangPack(
            code = "ta",
            services = listOf("எஸ்பிஐ", "எச்டிஎஃப்சி", "அமேசான்", "பிளிப்கார்ட்", "ஸ்விக்கி", "சொமாட்டோ", "யுபிஐ", "ஐஆர்சிடிசி", "ஜியோ", "ஏர்டெல்"),
            otpTemplates = listOf(
                { svc, otp, amt, ref, phone -> "$svc: உங்கள் சரிபார்ப்புக் குறியீடு $otp. தொகை $amt (குறிப்பு $ref). உதவி: $phone." },
                { svc, otp, amt, ref, phone -> "$svc ஓடிபி $otp ஆகும். ஆர்டர் #$ref ($amt). தொடர்பு கொள்ள $phone." },
                { svc, otp, amt, ref, phone -> "$svc பாதுகாப்புக் குறியீடு: $otp\nபரிவர்த்தனை $ref ($amt). எண் $phone." },
                { svc, otp, amt, ref, phone -> "ஒருமுறை கடவுச்சொல் $otp பயன்படுத்தவும் ($svc, $amt, #$ref). உதவி $phone." }
            ),
            expirySec30 = "30 வினாடிகள் உள் செல்லுபடியாகும்.",
            expirySec45 = "45 விநாடிகள் செல்லுபடியாகும்.",
            expiryMin2 = "2 நிமிடங்கள் செல்லுபடியாகும்.",
            expiryMin5 = "5 நிமிடம் செல்லுபடியாகும்.",
            expiryMin10 = "அடுத்த 10 நிமிடங்கள்.",
            expiryHour1 = "1 மணி செல்லுபடியாகும்.",
            expiryNoFalseMonths = "சலுகை 3 மாதங்கள் செல்லுபடியாகும்.",
            digitConverter = { toIndicDigits(it, '\u0BE6') },
            negativeTemplates = listOf(
                { svc, amt, ref -> "$svc தகவல்: உங்கள் கணக்கிலிருந்து $amt பற்று செய்யப்பட்டது. குறிப்பு $ref. உதவி 1800-102-1290." },
                { svc, amt, ref -> "$svc ரசீது: பில் #$ref க்கு $amt செலுத்தப்பட்டது. உங்கள் ஓடிபியைப் பகிர வேண்டாம்." },
                { svc, amt, ref -> "$svc டெலிவரி: பார்சல் #$ref அனுப்பப்பட்டது ($amt). வாடிக்கையாளர் சேவை 1800-103-4444." }
            )
        ),
        LangPack(
            code = "gu",
            services = listOf("એસબીઆઈ", "એચડીએફસી", "ગૂગલ પે", "ફોનપે", "અમેઝોન", "ફ્લિપકાર્ટ", "સ્વિગી", "ઝોમેટો", "યુપીઆઈ", "આઈઆરસીટીસી"),
            otpTemplates = listOf(
                { svc, otp, amt, ref, phone -> "$svc: તમારો ચકાસણી કોડ $otp છે. રકમ $amt (સંદર્ભ $ref). મદદ: $phone." },
                { svc, otp, amt, ref, phone -> "$svc ઓટીપી $otp છે. ઓર્ડર #$ref ($amt). હેલ્પલાઇન $phone." },
                { svc, otp, amt, ref, phone -> "$svc સુરક્ષા કોડ: $otp\nવ્યવહાર $ref ($amt). સંપર્ક $phone." },
                { svc, otp, amt, ref, phone -> "વન ટાઇમ પાસવર્ડ $otp વાપરો ($svc, $amt, #$ref). નંબર $phone." }
            ),
            expirySec30 = "30 સેકન્ડ માટે માન્ય.",
            expirySec45 = "45 સેકંડ માં માન્ય.",
            expiryMin2 = "2 મિનિટ માટે માન્ય.",
            expiryMin5 = "5 મિનિટ સુધી માન્ય.",
            expiryMin10 = "માત્ર 10 મિનિટ.",
            expiryHour1 = "1 કલાક માટે માન્ય.",
            expiryNoFalseMonths = "ઓફર 3 મહિના માટે માન્ય છે.",
            digitConverter = { toIndicDigits(it, '\u0AE6') },
            negativeTemplates = listOf(
                { svc, amt, ref -> "$svc સંદેશ: ખાતામાંથી $amt ઉધાર થયા છે. સંદર્ભ $ref. ટોલ ફ્રી 1800-180-1290." },
                { svc, amt, ref -> "$svc રસીદ: બિલ #$ref માટે $amt ની ચુકવણી સફળ. ઓટીપી કોઈની સાથે શેર કરશો નહીં." },
                { svc, amt, ref -> "$svc ડિલિવરી: ઓર્ડર #$ref મોકલાયો છે ($amt). ગ્રાહક સેવા 1800-202-6161." }
            )
        )
    )

    private fun buildVectorsForLanguage(pack: LangPack): List<Vector> {
        val vectors = ArrayList<Vector>(300)
        val phoneDistractors = listOf("1-800-935-9935", "1800-103-4786", "+91 800-180-1290", "080-47181888", "800-555-0199")
        val amountDistractors = listOf("$249.99", "INR 4,500.00", "EUR 128.50", "Rs. 990.00", "USD 79.00")
        val alnumPool = listOf("N2F6T6", "L65XL2", "7KM8P", "4A8K9M2P", "862AAD", "9RF2K", "B7X9Q4", "K3M8V2", "P9D4W7", "X6T2N9")

        // Bucket A (80 vectors): Native-script standard SMS/push templates with amounts, refs, toll-free distractors
        for (i in 0 until 80) {
            val svc = pack.services[i % pack.services.size]
            val tmpl = pack.otpTemplates[i % pack.otpTemplates.size]
            val len = when (i % 4) {
                0 -> 6
                1 -> 4
                2 -> 5
                else -> 8
            }
            val baseNum = 100_000 + (i * 7919) % 890_000
            val otp = when (len) {
                4 -> (1000 + (i * 97) % 8999).toString()
                5 -> (10000 + (i * 613) % 89999).toString()
                8 -> (10000000 + (i * 104729) % 89999999).toString()
                else -> baseNum.toString()
            }
            val amt = amountDistractors[i % amountDistractors.size]
            val ref = "REF-${202600 + i}"
            val phone = phoneDistractors[i % phoneDistractors.size]
            val body = tmpl(svc, otp, amt, ref, phone)
            vectors.add(Vector(pack.code, "BucketA-NativeSMS-$i", svc, body, null, otp, null))
        }

        // Bucket B (40 vectors): Alphanumeric 2FA tokens (Battle.net/Steam/Microsoft/GST) + multiline + HTML
        for (i in 0 until 40) {
            val svc = pack.services[i % pack.services.size]
            val code = alnumPool[i % alnumPool.size]
            val ref = "REQ${5100 + i}"
            val msg = when (i % 4) {
                0 -> Vector(
                    pack.code, "BucketB-BattlenetNotif-$i", "Battle.net",
                    "$svc\nBattle.net Account Verification\n$code\nRef $ref", null, code, null
                )
                1 -> Vector(
                    pack.code, "BucketB-EmailLine-$i", "$svc Account Verification",
                    "Here's your security code:\n$code\n\nBlizzard / $svc Ref: $ref. Gangnam-gu 06164.", null, code, null
                )
                2 -> Vector(
                    pack.code, "BucketB-HTML-$i", "$svc",
                    "", "<div><p>$svc security code</p><h2>$code</h2><footer>Order #$ref | Support 1800-103-4786</footer></div>", code, null
                )
                else -> Vector(
                    pack.code, "BucketB-DirectAlnum-$i", svc,
                    "Use verification code $code for $svc ($ref). Amount $19.99. Support: 1-800-275-2273.", null, code, null
                )
            }
            vectors.add(msg)
        }

        // Bucket C (80 vectors): Multilingual Expiry + Conflict Resolution + Months False-Positive Trap
        val expiryCases: List<Pair<String, Long?>> = listOf(
            pack.expirySec30 to 30_000L,
            pack.expirySec45 to 45_000L,
            pack.expiryMin2 to 2 * 60_000L,
            pack.expiryMin5 to 5 * 60_000L,
            pack.expiryMin10 to 10 * 60_000L,
            pack.expiryHour1 to 60 * 60_000L,
            "${pack.expiryMin5} ${pack.expiryMin2}" to 2 * 60_000L,
            "${pack.expiryHour1} ${pack.expirySec45}" to 45_000L,
            "${pack.expiryMin10} ${pack.expirySec30}" to 30_000L,
            pack.expiryNoFalseMonths to null
        )
        for (i in 0 until 80) {
            val svc = pack.services[i % pack.services.size]
            val tmpl = pack.otpTemplates[i % pack.otpTemplates.size]
            val otp = (200_000 + (i * 3571) % 790_000).toString()
            val (expPhrase, expDelta) = expiryCases[i % expiryCases.size]
            val body = "${tmpl(svc, otp, "$49.00", "EX-${900 + i}", "1800-102-4769")}\n$expPhrase"
            vectors.add(Vector(pack.code, "BucketC-Expiry-$i", svc, body, null, otp, expDelta))
        }

        // Bucket D (40 vectors): Regional script digits, W3C WebOTP, platform prefix & notification copy actions
        for (i in 0 until 40) {
            val svc = pack.services[i % pack.services.size]
            val asciiOtp = (300_000 + (i * 4999) % 690_000).toString()
            val msg = when (i % 4) {
                0 -> {
                    val localizedOtp = pack.digitConverter(asciiOtp)
                    val localizedAmt = pack.digitConverter("1500")
                    val body = pack.otpTemplates[0](svc, localizedOtp, localizedAmt, "LOC${10 + i}", "18001030")
                    Vector(pack.code, "BucketD-RegionalDigits-$i", svc, body, null, asciiOtp, null)
                }
                1 -> Vector(
                    pack.code, "BucketD-WebOTP-$i", null,
                    "Your $svc verification code is:\n\n@${svc.replace(" ", "")}.example.com #$asciiOtp", null, asciiOtp, null
                )
                2 -> Vector(
                    pack.code, "BucketD-GooglePrefix-$i", null,
                    "G-$asciiOtp is your Google verification code. Don't share with anyone.", null, asciiOtp, null
                )
                else -> Vector(
                    pack.code, "BucketD-QuickActionCopy-$i", svc,
                    "Copy OTP: $asciiOtp | $svc transaction Ref 819204", null, asciiOtp, null
                )
            }
            vectors.add(msg)
        }

        // Bucket E (60 vectors): Adversarial negative receipts, debits, helpline alerts & promos (must return null!)
        for (i in 0 until 60) {
            val svc = pack.services[i % pack.services.size]
            val tmpl = pack.negativeTemplates[i % pack.negativeTemplates.size]
            val amt = amountDistractors[i % amountDistractors.size]
            val ref = "${88010200 + i * 37}"
            val body = tmpl(svc, amt, ref)
            vectors.add(Vector(pack.code, "BucketE-Negative-$i", svc, body, null, null, null))
        }

        assertEquals("Expected exact 300 vectors for language ${pack.code}", 300, vectors.size)
        return vectors
    }

    private fun verifyLanguagePack(code: String) {
        val pack = packs.first { it.code == code }
        val vectors = buildVectorsForLanguage(pack)
        val baseNow = System.currentTimeMillis()
        val failures = mutableListOf<String>()

        for ((idx, v) in vectors.withIndex()) {
            val receivedMs = if (v.expectedExpiryDeltaMs != null || v.category.startsWith("BucketC-")) baseNow else 0L
            val res = OtpExtractor.extractOtp(null, v.subject, v.body, v.html, receivedMs)
            if (v.expectedCode == null) {
                if (res != null) {
                    failures.add("#$idx [${v.lang}/${v.category}] Expected null but got '${res.code}' for: ${v.body}")
                }
            } else {
                if (res == null) {
                    failures.add("#$idx [${v.lang}/${v.category}] Expected '${v.expectedCode}' but got null for: ${v.body}")
                } else {
                    if (res.code != v.expectedCode) {
                        failures.add("#$idx [${v.lang}/${v.category}] Expected code '${v.expectedCode}' but got '${res.code}' for: ${v.body}")
                    }
                    if (v.category.startsWith("BucketC-")) {
                        val expectedExp = v.expectedExpiryDeltaMs?.let { baseNow + it }
                        if (res.expiresAt != expectedExp) {
                            failures.add("#$idx [${v.lang}/${v.category}] Expected expiry=${v.expectedExpiryDeltaMs}ms but got ${res.expiresAt?.minus(baseNow)}ms for: ${v.body}")
                        }
                    }
                }
            }
        }

        if (failures.isNotEmpty()) {
            fail("Language '${pack.code}' had ${failures.size}/${vectors.size} failures:\n" + failures.take(25).joinToString("\n"))
        }
    }

    @Test fun testTotalInventoryIsExactly5700Across19Languages() {
        assertEquals(19, packs.size)
        val total = packs.sumOf { buildVectorsForLanguage(it).size }
        assertEquals(5700, total)
    }

    @Test fun testLanguage300_en() = verifyLanguagePack("en")
    @Test fun testLanguage300_hi() = verifyLanguagePack("hi")
    @Test fun testLanguage300_es() = verifyLanguagePack("es")
    @Test fun testLanguage300_fr() = verifyLanguagePack("fr")
    @Test fun testLanguage300_de() = verifyLanguagePack("de")
    @Test fun testLanguage300_pt() = verifyLanguagePack("pt")
    @Test fun testLanguage300_ru() = verifyLanguagePack("ru")
    @Test fun testLanguage300_ja() = verifyLanguagePack("ja")
    @Test fun testLanguage300_zh() = verifyLanguagePack("zh")
    @Test fun testLanguage300_ar() = verifyLanguagePack("ar")
    @Test fun testLanguage300_it() = verifyLanguagePack("it")
    @Test fun testLanguage300_id() = verifyLanguagePack("id")
    @Test fun testLanguage300_tr() = verifyLanguagePack("tr")
    @Test fun testLanguage300_ko() = verifyLanguagePack("ko")
    @Test fun testLanguage300_bn() = verifyLanguagePack("bn")
    @Test fun testLanguage300_mr() = verifyLanguagePack("mr")
    @Test fun testLanguage300_te() = verifyLanguagePack("te")
    @Test fun testLanguage300_ta() = verifyLanguagePack("ta")
    @Test fun testLanguage300_gu() = verifyLanguagePack("gu")
}
