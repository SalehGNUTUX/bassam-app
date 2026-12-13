<div align="center">

<img src="assets/logo.png" width="128" alt="بسّام">

# بسّام

تطبيق **[منصة بسّام](https://bassam.social)**: موقع تواصل اجتماعي عربي حر على شبكة الاتحاد العالمية (Fediverse)

Bassam is a free Arabic social network on the fediverse. This repository holds the GNU/Linux desktop app and the Android app.

**الموقع / Website:** https://salehgnutux.github.io/bassam-app/

> تطبيق غير رسمي: ليس صادراً عن مشروع [HybridSocial](https://github.com/qfiber/hybridsocial) ولا عن مطوّريه.
> Unofficial app — not made by the HybridSocial project or its developers.

</div>

## التنزيل

كلّ النسخ في [صفحة آخر إصدار](https://github.com/SalehGNUTUX/bassam-app/releases/latest):

| النظام | الملف | الحجم |
|---|---|---|
| ديبيان، أوبونتو، مينت | `bassam-social_*_amd64.deb` (أو `arm64`) | 2.2 م.ب |
| فيدورا، أوبن سوزي | `bassam-social-*.x86_64.rpm` (أو `aarch64`) | 2.2 م.ب |
| أي توزيعة لينكس | `bassam-social_*_amd64.AppImage` (أو `aarch64`) | ~77 م.ب |
| أندرويد 7 فما فوق | `bassam-social-*.apk` | 0.6 م.ب |

حزم deb وrpm صغيرة لأنها تستعمل محرّك WebKit الموجود في النظام. أمّا AppImage فيحمل المحرّك معه ليعمل على أي توزيعة.

للتحقّق من سلامة الملفات: `sha256sum -c SHA256SUMS.txt`

> **من ثبّت نسخة أندرويد القديمة 0.1:** احذفها أولاً ثم ثبّت الجديدة. تغيّر مفتاح التوقيع، ولن يقبل أندرويد التحديث فوقها.

## سطح المكتب

- يعمل في شريط النظام. زرّ الإغلاق يُخفي النافذة، والخروج من قائمة الشريط.
- `Ctrl+Shift+B` يُظهر النافذة ويخفيها (في X11؛ قد لا يعمل في Wayland).
- `Ctrl` + `+` / `-` / `0` للتكبير والتصغير.
- التشغيل مع بدء النظام: من قائمة شريط النظام.
- الروابط خارج bassam.social تُفتح في متصفّحك.

> في GNOME يلزم إضافة [AppIndicator](https://extensions.gnome.org/extension/615/appindicator-support/) لتظهر أيقونة شريط النظام.

## البناء من المصدر

```
desktop/   تطبيق سطح المكتب (Tauri 2 + Rust)
site/      موقع التعريف (GitHub Pages)
android/   تطبيق أندرويد (Trusted Web Activity)
VERSION    رقم الإصدار الوحيد للمشروع كلّه
```

### سطح المكتب

```bash
# ديبيان/أوبونتو
sudo apt install libwebkit2gtk-4.1-dev libayatana-appindicator3-dev librsvg2-dev libxdo-dev libssl-dev build-essential
# Rust
curl --proto '=https' --tlsv1.2 -sSf https://sh.rustup.rs | sh

cd desktop
npx @tauri-apps/cli@2 dev     # تشغيل للتطوير
npx @tauri-apps/cli@2 build   # بناء الحزم في src-tauri/target/release/bundle/
```

### أندرويد

يحتاج JDK 17+ وAndroid SDK.

```bash
cd android
./gradlew assembleDebug       # app/build/outputs/apk/debug/
```

للتوقيع أنشئ `android/keystore.properties` (مستبعد من git):

```properties
storeFile=/path/to/bassam.keystore
storePassword=...
keyAlias=bassam
keyPassword=...
```

## إصدار جديد

```bash
scripts/set-version.sh 2.0.1   # يحدّث VERSION وCargo.toml وtauri.conf.json
# أضف قسم "## 2.0.1" في CHANGELOG.md
git commit -am "2.0.1" && git tag v2.0.1 && git push --follow-tags
```

يبني GitHub Actions كلّ النسخ وينشرها في إصدار واحد.

## المستودعات السابقة

حلّ هذا المستودع محلّ `bassam-gnu-linux` (سطح المكتب، Electron) و`bassam_android` (أندرويد). الإصدار 2.0.0 أوّل إصدار موحّد.

## الترخيص

رخصة غنو العمومية، الإصدار 3 — [GNU GPLv3](LICENSE).

وخادم بسّام يعمل على [HybridSocial](https://github.com/qfiber/hybridsocial) المرخّص بـ GNU AGPLv3.
