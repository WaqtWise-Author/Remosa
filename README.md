# Remosa

الموبايل يبقى ماوس وكيبورد وريموت ميديا لجهاز ويندوز، عن طريق الواي فاي (بتشفير كامل) أو البلوتوث.
المشروع للاستخدام الشخصي، ومخصص لويندوز 10/11 وأندرويد 9 أو أحدث.

This is a Windows and Android only version of [Beckon](https://github.com/omsingh02/beckon) by Om Singh.
It is used under the MIT license, whose text and copyright notice stay in [LICENSE](LICENSE).

## البناء على GitHub

1. ارفع الملفات على الريبو.
2. افتح **Actions → CI → Run workflow**.
3. لما يخلص، نزّل من صفحة التشغيل (تحت، في **Artifacts**):
   - `release-windows`: فيه المُثبّت `remosa-...-setup.exe`.
   - `release-android`: فيه ملف الـ APK.

### مفتاح توقيع الأندرويد

من غير مفتاح ثابت، كل APK بيتوقّع بمفتاح مؤقت، والموبايل هيطلب مسح النسخة القديمة قبل كل تحديث.
عشان كل نسخة تتسطب فوق اللي قبلها، ضيف في **Settings → Secrets and variables → Actions**:

| الاسم | القيمة |
| :--- | :--- |
| `ANDROID_KEYSTORE_BASE64` | ملف المفتاح (keystore) بصيغة base64 |
| `ANDROID_KEYSTORE_PASSWORD` | كلمة سر المفتاح |
| `ANDROID_KEY_ALIAS` | `remosa` |

## التشغيل

1. سطّب Remosa على الويندوز وافتحه. هتظهر صفحة فيها QR.
2. افتح التطبيق على الموبايل (على نفس الشبكة) واضغط **Scan QR code**.

### شاشة الـ PIN

ويندوز مش بيقبل كتابة على شاشة الدخول غير من النظام نفسه، فده بيتم بخدمة صغيرة بتتسطب مرة واحدة بموافقة الأدمن:
من المُثبّت، أو من صفحة الـ QR في قسم **Windows sign-in screen**.

- بتشتغل والجهاز مقفول، أو قبل ما أي حد يسجل دخول. مش بتكتب في أي وقت تاني، ولا بترد على رسائل طلب صلاحية الأدمن.
- أي موبايل مقترن يقدر يوصل لشاشة الدخول، ولسه محتاج يعرف الـ PIN.
- لو الجهاز بيطلب Ctrl+Alt+Del قبل الـ PIN، لازم تتضغط من كيبورد الجهاز.
- السجل: `C:\Program Files\Remosa Sign-in\remosa.log`

### تشغيل الجهاز من النوم

لما الجهاز يكون نايم أو مقفول، بيظهر جنبه في التطبيق زرار **Wake**. لازم الموبايل يكون اتصل بالجهاز مرة على الأقل بالنسخة دي، عشان يعرف عنوان كارت الشبكة. وعلى الكمبيوتر، مرة واحدة:

1. وصّل الجهاز بالراوتر بكابل. قليل من الأجهزة بتصحى عن طريق الواي فاي.
2. من إعدادات الـ BIOS فعّل **Wake on LAN** (أحيانًا اسمها Power on by PCI-E).
3. من **Device Manager** افتح كارت الشبكة، ومن **Power Management** علّم على **Allow this device to wake the computer**.
4. عشان يصحى كمان بعد Shut down كامل، اقفل **Turn on fast startup** من إعدادات الطاقة.

الموبايل لازم يكون على نفس الشبكة. وبعد ما الجهاز يصحى، تقدر تكتب الـ PIN من الموبايل عن طريق خدمة شاشة الدخول.

## اللي بيميّز Remosa عن Beckon

الاتنين ممكن يتسطبوا جنب بعض على نفس الجهاز ونفس الموبايل، لأن كل دول مختلفين:

| | Remosa |
| :--- | :--- |
| هوية تطبيق الأندرويد | `app.remosa` |
| فولدر البرنامج | `%LOCALAPPDATA%\Programs\Remosa` |
| فولدر الإعدادات والسجل | `%APPDATA%\Remosa` |
| خدمة شاشة الدخول | `RemosaSignIn` |
| المنفذ | UDP `27631` |
| رابط الاقتران | `remosa://pair` |

## لو الموبايل مش شايف الجهاز

- لازم الاتنين على نفس الشبكة، وRemosa شغال على الجهاز.
- اسمح للمنفذ في جدار الحماية (PowerShell كأدمن):

```powershell
New-NetFirewallRule -DisplayName "Remosa" -Direction Inbound -LocalPort 27631 -Protocol UDP -Action Allow
```

## للمطوّر

| الفولدر | فيه إيه |
| :--- | :--- |
| `android/` | تطبيق الموبايل (Kotlin / Compose) |
| `crates/remosa-tray` | برنامج الويندوز: أيقونة جنب الساعة وصفحة الـ QR |
| `crates/remosa-signin` | خدمة شاشة الـ PIN |
| `crates/remosa-server` | الاتصال بالموبايل، ونسخة تشتغل من سطر الأوامر |
| `crates/remosa-platform` | الماوس والكيبورد والحافظة في ويندوز |
| `crates/remosa-crypto`، `remosa-protocol`، `remosa-update` | التشفير، وشكل الرسائل، والتحديثات |
| `packaging/` | المُثبّت والأيقونة |
| `docs/manual-testing.md` | قائمة تجارب على أجهزة حقيقية |

```bash
cargo test --workspace --locked
```

```bash
cd android && ./gradlew assembleDebug testDebugUnitTest lintDebug
```
