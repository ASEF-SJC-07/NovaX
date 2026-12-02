# NovaX

NovaX یک کلاینت مدیریت پروکسی با هدف پشتیبانی از Android و Windows و دو موتور Xray و Clash (Mihomo) است.

## وضعیت فعلی

- Android: کلاینت Kotlin و Jetpack Compose با موتور Xray.
- Windows: رابط دسکتاپ اولیه با انتخاب موتور، واردکردن فایل کانفیگ و اجرای فرایند هسته.
- Clash: فایل‌های YAML با پسوند `.yaml` و `.yml`.
- Xray: فایل‌های JSON.

## ساخت Android

با JDK 17 و Android SDK:
```bash
gradle :app:assembleRelease
```
برای APK انتشار، Secretهای امضای دائمی در GitHub Actions لازم‌اند.

## ساخت Windows

با JDK 17:
```powershell
gradle :desktop:packageReleaseExe :desktop:packageReleaseMsi
```
خروجی EXE و MSI در `desktop/build/compose/binaries/main-release` قرار می‌گیرد.

## فایل‌های هسته Windows

برای اجرا باید `xray.exe` و `mihomo.exe` در پوشه `cores` کنار برنامه باشند. نسخه اولیه دسکتاپ فعلاً فایل کانفیگ را اعتبارسنجی و فرایند هسته را اجرا/متوقف می‌کند. راه‌اندازی TUN، تنظیم خودکار پراکسی سیستم، مدیریت دسترسی Administrator و یکپارچه‌سازی کامل قابلیت‌های Clash هنوز تکمیل نشده‌اند؛ بنابراین این خروجی را نباید کلاینت نهایی با تمام قابلیت‌های شبکه تلقی کرد.

Cloudflare Worker جزو محصول NovaX نیست.
