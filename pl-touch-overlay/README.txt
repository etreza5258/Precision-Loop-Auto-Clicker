PL Touch Overlay

ساخت خودکار:
1) به Actions مخزن بروید.
2) workflow با نام Build PL Touch Overlay را اجرا کنید.
3) Artifact با نام PL-Touch-Overlay-debug را دانلود کنید.

پیش‌نیاز گوشی:
- Termux نصب باشد.
- ابزار در مسیر زیر ساخته شده باشد:
  /data/data/com.termux/files/home/pl-touch/pl-touch/pl-touch
- Magisk و su فعال باشند.
- مجوز نمایش روی برنامه‌های دیگر به APK داده شود.

زمان‌بندی:
- زمان هدف با ساعت محلی گوشی و قالب HH:mm:ss.SSS وارد می‌شود.
- اگر زمان واردشده گذشته باشد، برای روز بعد در نظر گرفته می‌شود.
- تعداد لمس و فاصله بین شروع لمس‌ها قابل تنظیم است.
- فاصله 2 ms یک هدف زمان‌بندی است؛ دقت واقعی به زمان‌بندی کرنل، uinput و سخت‌افزار وابسته است.
- سورس C جدید در termux/src/pl_touch.c قرار دارد. برای جایگزینی سورس و ساخت مجدد در Termux:
  curl -L https://raw.githubusercontent.com/etreza5258/Precision-Loop-Auto-Clicker/main/pl-touch-overlay/termux/src/pl_touch.c -o /data/data/com.termux/files/home/pl-touch/pl-touch/src/pl_touch.c
  cd /data/data/com.termux/files/home/pl-touch/pl-touch
  bash build-termux.sh

دکمه شناور همچنان برای ارسال لمس فوری در مختصات 270,480 باقی مانده است.
