# انتشار Android ARM64 و به‌روزرسانی درون‌برنامه

<div dir="rtl" align="right">

[English](android-release.md) · فارسی

اندروید بخشی از انتشار اصلی <span dir="ltr">`sarbazips-del/ps5-dump-forge`</span> است، نه یک انتشار مستقل برای اندروید. برچسب <span dir="ltr">`vX.Y.Z`</span> و کامیت، نسخهٔ <span dir="ltr">Cargo</span>، <span dir="ltr">Tauri</span> و <span dir="ltr">npm</span> مشترک‌اند. مقدار <span dir="ltr">`versionName`</span> دقیقاً <span dir="ltr">`X.Y.Z`</span> است و پسوند اندروید ندارد. فرمول <span dir="ltr">`versionCode`</span> برابر <span dir="ltr">`major * 1_000_000 + minor * 1_000 + patch`</span> است؛ بخش اصلی از ۰ تا ۲۱۰۰، بخش‌های فرعی و وصله از ۰ تا ۹۹۹ و نتیجه از ۱ تا <span dir="ltr">`2_100_000_000`</span> است. برای <span dir="ltr">`0.7.2`</span> مقدار <span dir="ltr">`7002`</span> و برای <span dir="ltr">`0.8.0`</span> مقدار <span dir="ltr">`8000`</span> است. با ارسال برچسب، همهٔ پلتفرم‌های فعلی و اندروید با هم ساخته می‌شوند؛ انتشار به موفقیت اندروید وابسته است و فقط یک **پیش‌نویس** برای بررسی دستی ایجاد می‌کند. اجرای دستی <span dir="ltr">`workflow_dispatch`</span> فایل‌ها را می‌سازد ولی چیزی منتشر نمی‌کند. انتشارهای عمومی قدیمی تغییر یا بازنویسی نمی‌شوند.

## فایل‌های انتشار

- <span dir="ltr">`ps5-dump-forge-X.Y.Z-android-arm64-v8a.apk`</span>: فایل خام، امضاشده و غیرقابل‌اشکال‌زدایی، فقط برای <span dir="ltr">ARM64</span>؛ نه <span dir="ltr">AAB</span>، نه داخل <span dir="ltr">`ZIP`</span> و نه بستهٔ تقسیم‌شده.
- <span dir="ltr">`ps5-dump-forge-X.Y.Z-android-arm64-v8a.apk.sha256`</span>: یک خط <span dir="ltr">`sha256sum`</span> با نام دقیق <span dir="ltr">APK</span> که کنار آن در همان انتشار قرار می‌گیرد.
- <span dir="ltr">`SHA256SUMS`</span>: فایل <span dir="ltr">APK</span> را همراه باینری‌های فعلی فهرست می‌کند؛ فایل checksum جداگانه باقی می‌ماند.

برای مثال برچسب <span dir="ltr">`v0.8.0`</span> فایل‌های <span dir="ltr">`ps5-dump-forge-0.8.0-android-arm64-v8a.apk`</span> و <span dir="ltr">`ps5-dump-forge-0.8.0-android-arm64-v8a.apk.sha256`</span> را منتشر می‌کند. شناسهٔ برنامه <span dir="ltr">`io.github.quer3q.ps5_dump_forge`</span> و حداقل نسخهٔ اندروید ۷٫۰ (<span dir="ltr">API 24</span>) است. فایل شامل <span dir="ltr">`lib/arm64-v8a/libps5_dump_forge_gui.so`</span> و هیچ معماری بومی دیگری نیست.

## امضای پایدار

از یک کلید پایدار موجود استفاده کنید یا برای نخستین انتشار اندروید فقط یک بار آن را پیکربندی کنید. هرگز کلید یا رمز را در مخزن نگه ندارید، چاپ نکنید، از کلید اشکال‌زدایی استفاده نکنید و کلید تولیدی موقت نسازید. برای همهٔ انتشارها همان گواهی لازم است: اندروید به‌روزرسانی با گواهی متفاوت را نمی‌پذیرد. اگر پیش‌تر <span dir="ltr">APK</span> منتشر شده باشد، <span dir="ltr">CI</span> پیش از ساخت نسخهٔ جدید، کد نسخه و گواهی آن را بررسی می‌کند.

رمزهای مخزن در <span dir="ltr">GitHub Actions</span>:

| نام | کاربرد |
|---|---|
| <span dir="ltr">`ANDROID_SIGNING_KEYSTORE_BASE64`</span> | کلید پایدار <span dir="ltr">JKS/PKCS12</span> با کدگذاری <span dir="ltr">Base64</span>؛ فقط در مسیر موقت اجراکننده با دسترسی <span dir="ltr">`0600`</span> باز می‌شود و سپس حذف می‌شود. |
| <span dir="ltr">`ANDROID_KEY_ALIAS`</span> | نام کلید در فایل کلید پایدار. |
| <span dir="ltr">`ANDROID_KEYSTORE_PASSWORD`</span> | رمز فایل کلید. |
| <span dir="ltr">`ANDROID_KEY_PASSWORD`</span> | رمز ورودی کلید. |

متغیرهای مخزن:

| نام | کاربرد |
|---|---|
| <span dir="ltr">`ANDROID_SIGNING_CERT_SHA256`</span> | اثر انگشت عمومی <span dir="ltr">SHA-256</span> گواهی (۶۴ رقم هگزادسیمال، با یا بدون دونقطه)؛ باید با نام کلید و امضای <span dir="ltr">APK</span> یکسان باشد. |
| <span dir="ltr">`ANDROID_KEYSTORE_TYPE`</span> | اختیاری؛ پیش‌فرض <span dir="ltr">`JKS`</span> است. برای نوع مناسب، <span dir="ltr">`PKCS12`</span> تنظیم کنید. |
| <span dir="ltr">`ANDROID_MIN_VERSION_CODE`</span> | اختیاری؛ کف عددی برای انتشار اندرویدی که خارج از تاریخچهٔ این مخزن منتشر شده؛ کد بعدی باید بزرگ‌تر باشد. |

برای ساخت محلی، به‌جای <span dir="ltr">`ANDROID_SIGNING_KEYSTORE_BASE64`</span> مقدار <span dir="ltr">`ANDROID_KEYSTORE_PATH`</span> لازم است؛ بقیهٔ نام‌ها یکسان‌اند. فایل کلید را بیرون از مخزن نگه دارید. ساخت بدون امضا یا با کلید اشکال‌زدایی جایگزین نمی‌شود. اجرای آزمایشی هم به همان کلید پایدار نیاز دارد و چیزی منتشر نمی‌کند.

## ساخت و تأیید

پیش‌نیازها: <span dir="ltr">Node LTS</span>، <span dir="ltr">Rust 1.100.0</span> از <span dir="ltr">`rust-toolchain.toml`</span> با هدف <span dir="ltr">`aarch64-linux-android`</span>، <span dir="ltr">JDK 21</span>، سکوی <span dir="ltr">Android SDK 36</span>، ابزار ساخت <span dir="ltr">`37.0.0`</span>، <span dir="ltr">`NDK 29.0.14206865`</span> و <span dir="ltr">Gradle 9.6.1</span> موجود در مخزن. متغیرهای <span dir="ltr">`ANDROID_HOME`/`ANDROID_SDK_ROOT`</span> و <span dir="ltr">`JAVA_HOME`</span> باید به ابزارهای نصب‌شده اشاره کنند. اسکریپت رابط را می‌سازد، ساخت <span dir="ltr">Tauri ARM64 Release</span> را اجرا می‌کند، معماری <span dir="ltr">ZIP/ELF</span>، شناسه و نسخهٔ بسته، نبود حالت اشکال‌زدایی و نبود بستهٔ تقسیم‌شده، امضای <span dir="ltr">APK</span> و گواهی پایدار را بررسی می‌کند و فایل خام و checksum را در <span dir="ltr">`dist/`</span> یا <span dir="ltr">`DIST_DIR`</span> می‌نویسد.

<div dir="ltr" align="left">

```sh
node scripts/android-release-version.mjs
node scripts/android-release-version.mjs --test-version 0.8.0
node app/scripts/check-android-update.mjs
node app/scripts/check-update.mjs
(cd app && npm ci && npm run build && npm run build:http)
# With persistent signing material supplied securely in the environment:
scripts/release-android.sh
(cd dist && sha256sum --check ps5-dump-forge-0.7.2-android-arm64-v8a.apk.sha256)
# After the Android build has generated Tauri's Gradle project files:
app/src-tauri/gen/android/gradlew -p app/src-tauri/gen/android :app:testUniversalReleaseUnitTest
```

</div>

گزینهٔ <span dir="ltr">`--test-version`</span> فقط نام و نسخه را آزمایش می‌کند؛ نسخهٔ اصلی را تغییر نمی‌دهد یا برچسب نمی‌سازد. اسکریپت محلی فقط فایل‌ها را می‌سازد و تأیید می‌کند؛ برچسب، انتشار یا بارگذاری ایجاد نمی‌کند. مرحلهٔ انتشار گردش‌کار به همهٔ پلتفرم‌های موجود و <span dir="ltr">`android`</span> وابسته است، نام دقیق فایل‌ها و checksum را بررسی می‌کند و فقط برای ارسال یک برچسب پایدار که کامیتش از شاخهٔ <span dir="ltr">`main`</span> قابل دسترس است، پیش‌نویس می‌سازد. انتشار قدیمی ویرایش نمی‌شود.

## ایمنی به‌روزرسانی درون‌برنامه

برنامهٔ اندروید فهرست انتشارها را از <span dir="ltr">`https://api.github.com/repos/sarbazips-del/ps5-dump-forge/releases?per_page=100`</span> می‌گیرد و فقط صفحه‌بندی همان مخزن را دنبال می‌کند. پیش‌نویس، پیش‌انتشار، برچسب مستقل اندروید، کاهش نسخه و انتشار بدون دقیقاً یک <span dir="ltr">APK</span> و checksum با نام و نشانی صحیح نادیده گرفته می‌شوند. فایل checksum باید فقط یک <span dir="ltr">`SHA-256`</span> معتبر داشته باشد و اگر <span dir="ltr">GitHub</span> مقدار جداگانه‌ای برای <span dir="ltr">APK</span> ارائه کند، باید یکسان باشند. انتخابگرها و منابع به‌روزرسانی دسکتاپ و <span dir="ltr">PS5</span> تغییری نمی‌کنند.

فایل <span dir="ltr">APK</span> از طریق <span dir="ltr">HTTPS</span> در حافظهٔ خصوصی برنامه دانلود می‌شود؛ تغییر مسیر فقط به <span dir="ltr">GitHub</span> و میزبان‌های رسمی فایل‌های انتشار مجاز است. بخش بومی اندازه، <span dir="ltr">SHA-256</span>، شناسهٔ بسته، <span dir="ltr">`versionName`/`versionCode`</span>، نبود حالت اشکال‌زدایی و بستهٔ تقسیم‌شده، کتابخانه‌های فقط <span dir="ltr">ARM64</span> و گواهی امضای برنامهٔ نصب‌شده را پیش از باز کردن نصب‌کننده از طریق <span dir="ltr">FileProvider</span> بررسی می‌کند. برنامه هرگز نصب بی‌صدا انجام نمی‌دهد یا از حافظهٔ عمومی استفاده نمی‌کند. در صورت نیاز، تنظیمات مجوز نصب از برنامه‌های ناشناس را باز می‌کند؛ کاربر باید مجوز دهد و نصب را تأیید کند. دانلود قابل لغو است و فایل‌های ناقص یا ناموفق حذف می‌شوند. نصب فعلی با گواهی متفاوت نباید توسط به‌روزرسانی جایگزین شود.

</div>
