<p align="center">
  <img src="telegram.svg" width="96" alt="TelegramFreeRich Android">
</p>

<h1 align="center">TelegramFreeRich — نسخه اندروید</h1>

<p align="center"><strong>ویرایشگر متن پیشرفته تلگرام برای اندروید — رایگان و بدون نیاز به پرمیوم</strong></p>

<p align="center">
  <a href="README.md">🇬🇧 English</a> &nbsp;•&nbsp;
  <a href="#features">امکانات</a> &nbsp;•&nbsp;
  <a href="#quick-start">شروع سریع</a> &nbsp;•&nbsp;
  <a href="#build-from-source">ساخت از سورس</a>
</p>

---

نسخه اندروید پروژه متن‌باز [Aporis3674/TelegramFreeRich](https://github.com/Aporis3674/TelegramFreeRich).
با استفاده از Bot API 10.5 تلگرام، می‌توانید پیام‌های حرفه‌ای (تیتر، نقل‌قول، جدول، بلاک کد، اسپویلر، چک‌لیست، بخش بازشونده، فرمول و گالری) بسازید و مستقیماً در کانال یا گروه ارسال کنید — بدون نیاز به تلگرام پرمیوم.

---

<a id="features"></a>
## ✨ امکانات

- **ویرایشگر کامل و لمسی (TipTap 2 + React 19)** بهینه‌شده برای صفحه‌نمایش موبایل
- **پشتیبانی از Bot API 10.5**: تیترها، نقل‌قول، جدول، کد، اسپویلر، زیرنویس/بالانویس، چک‌لیست، گالری، سازگاری با `BotFullInfo` در `getMe` و **ارسال مستقیم عکس، ویدیو و فایل صوتی از حافظه گوشی** داخل پیام پیشرفته از طریق `InputRichMessage.media` (`attach://` بدون نیاز به سایت واسط!)
- **پیش‌نمایش زنده تلگرام**: مشاهده ظاهر پیام قبل از ارسال به‌صورت تمام‌صفحه در موبایل
- **دوزبانه (فارسی و انگلیسی)** با پشتیبانی کامل از راست‌به‌چپ (RTL)
- **تم تیره و روشن** مطابق ظاهر تلگرام
- **پشتیبانی از پروکسی**: حالت `system` (سازگار با VPN گوشی)، `direct` و `manual` برای SOCKS5/HTTP (مثل `v2rayNG` روی `127.0.0.1:10808`)
- **سبک و بدون وابستگی سنگین**: فایل APK حدود ۲۵۰ کیلوبایت

---

<a id="quick-start"></a>
## 🚀 شروع سریع

۱. به [@BotFather](https://t.me/BotFather) پیام دهید، دستور `/newbot` را بزنید و توکن ربات را کپی کنید. سپس ربات را به‌عنوان ادمین به کانال یا گروه اضافه کنید.
۲. فایل APK را از بخش **Releases** دانلود و نصب کنید (یا خودتان از سورس بسازید).
۳. در برنامه روی آیکون تنظیمات (⚙) بزنید، توکن ربات و شناسه چت (`@channel` یا آیدی عددی) را وارد کرده، **تست اتصال** و سپس **ذخیره** را بزنید.

---

<a id="build-from-source"></a>
## 🛠 ساخت از سورس (Build from Source)

### پیش‌نیازها
- Node.js 18+
- Java JDK 17+
- ابزارهای بیلد اندروید (`aapt2`، `d8`، `apksigner`) و `android.jar` (API 34)

### ۱. نصب وابستگی‌ها و اجرای تست‌ها
```bash
npm install --ignore-scripts
npm test
```

### ۲. ساخت فایل APK با اسکریپت
```bash
chmod +x android/build-apk.sh
bash android/build-apk.sh
```
خروجی نهایی با نام `TelegramFreeRich-android.apk` در ریشه پروژه ساخته و امضا می‌شود.

### ۳. یا باز کردن در Android Studio
1. ابتدا دستور `npm run build:web` را اجرا کنید.
2. پوشه `android/` را در Android Studio باز کرده و بیلد بگیرید.

---

## 📄 مجوز (License)

منتشرشده تحت مجوز **MIT** — فایل [LICENSE](LICENSE) را ببینید. برگرفته از پروژه [TelegramFreeRich](https://github.com/Aporis3674/TelegramFreeRich).
