<!-- translated-from: README.md @ 5295b43dceb0 -->

<div dir="rtl">

<div align="center">

<img src="../media/logo.png" alt="Mika" width="88" />

# Mika

**مساعد ذكاء اصطناعي يعيش في هاتفك: قل جملة واحدة، وسينجز المهمة في الخلفية.**

يتحكم في التطبيقات، ويتصفح الويب، وينفّذ الشيفرات البرمجية، وينشئ الصور والفيديوهات، ويرد على المكالمات ويجريها، ويقرأ بيانات هاتفك ويكتبها. يعمل على شاشة خلفية مخفية، فتواصل استخدام هاتفك كالمعتاد.

<a href="https://github.com/wangzan101/Mika/releases/latest"><picture><source media="(prefers-color-scheme: dark)" srcset="../media/readme/download.ar.dark.svg" /><img src="../media/readme/download.ar.light.svg" height="102" alt="تنزيل APK" /></picture></a>&nbsp;<a href="https://github.com/wangzan101/Mika"><picture><source media="(prefers-color-scheme: dark)" srcset="../media/readme/star.ar.dark.svg" /><img src="../media/readme/star.ar.light.svg" height="102" alt="Star" /></picture></a>

<sub>Android 10+ · مفتوح المصدر ومجاني · بلا خادم · بلا root</sub><br/>
<sub><a href="#ابدأ-في-ثلاث-خطوات">ابدأ ↓</a> · <a href="../README.en.md">التوثيق</a></sub>

<a href="https://github.com/wangzan101/Mika"><img src="https://img.shields.io/github/stars/wangzan101/Mika?style=flat&logo=github&label=Star&color=FFD700" alt="النجوم" /></a> <a href="https://github.com/wangzan101/Mika/releases"><img src="https://img.shields.io/github/downloads/wangzan101/Mika/total?label=downloads&color=2ea043" alt="مرات التنزيل" /></a> <a href="https://github.com/wangzan101/Mika/releases/latest"><img src="https://img.shields.io/github/v/release/wangzan101/Mika?include_prereleases&label=version" alt="الإصدار" /></a> <a href="https://trendshift.io/repositories/326940#achievements"><img src="https://img.shields.io/badge/Trendshift-%231%20Kotlin%20daily%20%26%20weekly-555" alt="Trendshift: المركز الأول بين مستودعات Kotlin يوميًا وأسبوعيًا" /></a>

<img src="../media/readme/hero.webp" width="100%" alt="رسم متحرك تعريفي بـ Mika: يبدأ بشعار Mika وعبارة «مساعد الذكاء الاصطناعي الذي يعيش في هاتفك»؛ ثم تقول «قارن بين ثلاثة محلات شاي بالحليب قريبة وأعدّ جدولًا»، وتواصل تصفح هاتفك بينما يفتح Mika تطبيق توصيل طعام على شاشته الخلفية، ويقارن المحلات واحدًا تلو الآخر ويعيد إليك جدولًا؛ ثم ثلاثة تسجيلات شاشة حقيقية: مقارنة هاتفين على الويب في جدول، وحفظ ثلاثة مقاهٍ ظهرت على Xiaohongshu في Dianping، ورسم مخطط لفاتورة؛ وأخيرًا الأنواع الثمانية من الأشياء التي يستطيع فعلها" />

[English](../../README.md) · [简体中文](README.zh-CN.md) · [繁體中文](README.zh-Hant.md) · [日本語](README.ja.md) · [한국어](README.ko.md) · [Español](README.es.md) · [Türkçe](README.tr.md) · [Tiếng Việt](README.vi.md) · [Português](README.pt.md) · [Русский](README.ru.md) · [Bahasa Indonesia](README.id.md) · العربية · [فارسی](README.fa.md) · [ئۇيغۇرچە](README.ug.md) · [Uyghurche](README.ug-Latn.md)

<sub>هذه النسخة مترجمة من ملف README الإنجليزي؛ إن بدا لك شيء غير مألوف في الصياغة أو غير مطابق للأصل، فطلبات الدمج (PR) مرحَّب بها.</sub>

</div>

<table>
<tr>
<td align="center" width="20%" valign="top">📱<br/><b>لا يزاحمك على الشاشة</b><br/><sub>يعمل على شاشة خلفية منفصلة بينما تستخدم هاتفك</sub></td>
<td align="center" width="20%" valign="top">🧩<br/><b>يعمل مع أي تطبيق</b><br/><sub>يقرأ الشاشة ويجد الأزرار كما يفعل الإنسان، دون تكامل خاص بكل تطبيق</sub></td>
<td align="center" width="20%" valign="top">📲<br/><b>ثبّته وابدأ</b><br/><sub>ملف APK واحد: بلا root، ولا حاجة إلى إبقاء الهاتف موصولًا بحاسوب</sub></td>
<td align="center" width="20%" valign="top">🔒<br/><b>بياناتك تبقى على هاتفك</b><br/><sub>لا يوجد خادم لـ Mika؛ ولا يتواصل إلا مع النموذج الذي تختاره</sub></td>
<td align="center" width="20%" valign="top">🧠<br/><b>يتحسن مع الاستخدام</b><br/><sub>يتذكر تفضيلاتك ويحوّل المهام المنجزة إلى مهارات</sub></td>
</tr>
</table>

## ما الذي يمكنه فعله لك

قلها فقط. كل ما يلي تسجيل شاشة أو لقطة شاشة حقيقية من هاتف اختبار.

<sub>تستخدم بعض العروض تطبيقات شائعة في الصين: WeChat هو تطبيق المراسلة الرئيسي هناك، و Meituan لتوصيل الطعام، و Xiaohongshu (RED) و Dianping للعثور على أماكن تزورها. لكن Mika غير مرتبط بها؛ فهو يعمل مع أي تطبيق أو موقع على هاتفك.</sub>

<table>
<tr>
<th colspan="2" align="center">📱 التحكم في أي تطبيق</th>
<th align="center">🌐 تصفح الويب</th>
</tr>
<tr>
<td align="center" valign="top" width="33%"><img src="../media/readme/app-capsule-order.webp" width="220" alt="أثناء مشاهدة فيديو، انقر على الكبسولة وقل «اطلب الوجبة نفسها التي طلبتها آخر مرة من Meituan»؛ يفتح Mika تطبيق Meituan في العرض المباشر الصغير داخل الكبسولة، ويجد ذلك المطعم ويتوقف قبل الدفع لينتظرك؛ ولا يتوقف الفيديو أبدًا" /><br/><b>«اطلب الوجبة نفسها التي طلبتها آخر مرة من Meituan»</b><br/><sub>تقولها من الكبسولة أثناء تشغيل الفيديو؛ ويتوقف قبل الدفع لينتظر موافقتك</sub></td>
<td align="center" valign="top" width="33%"><img src="../media/readme/app-ask-screen-save.webp" width="220" alt="أثناء تصفح قائمة مقاهٍ على Xiaohongshu، انقر على الكبسولة واختر «اسأل عن هذه الشاشة» وقل «احفظ أول ثلاثة في Dianping»؛ يفتح Mika تطبيق Dianping في الخلفية ويحفظها واحدًا تلو الآخر" /><br/><b>«احفظ أول ثلاثة في Dianping»</b><br/><sub>«اسأل عن هذه الشاشة» على قائمة في Xiaohongshu؛ فيبحث عن كل مكان ويحفظه</sub></td>
<td align="center" valign="top" width="33%"><img src="../media/readme/web-compare-phones.webp" width="220" alt="يتنقل المتصفح الخلفي بين صفحات الويب ويظهر في المحادثة جدول مقارنة بين هاتفين" /><br/><b>«قارن بين iPhone 17 Pro و Xiaomi 17 Pro في جدول»</b><br/><sub>يقرأ المواقع الرسمية والمراجعات في المتصفح الخلفي، مع المصادر</sub></td>
</tr>
<tr>
<th colspan="2" align="center">🧮 الملفات والحسابات</th>
<th align="center">🎨 الصور والفيديوهات</th>
</tr>
<tr>
<td align="center" valign="top"><img src="../media/readme/files-bill-chart.webp" width="220" alt="أرسل فاتورة فيشغّل Mika شيفرة Python ليرسم مخططًا للإنفاق" /><br/><b>«أين ذهبت أموالي الشهر الماضي؟ ارسم مخططًا»</b><br/><sub>يشغّل Python على الهاتف ويرد بمخطط وبضع خلاصات</sub></td>
<td align="center" valign="top"><img src="../media/readme/files-receipts-pdf.webp" width="220" alt="يختار صور إيصالات هذا الشهر من معرض الصور ويجمعها في ملف PDF واحد داخل المحادثة" /><br/><b>«اجمع صور إيصالات هذا الشهر في ملف PDF واحد»</b><br/><sub>يختار الإيصالات من المعرض ويرسل ملف PDF إلى المحادثة</sub></td>
<td align="center" valign="top"><img src="../media/readme/gen-poster.webp" width="220" alt="ملصق بلون بيج على طراز بطاقات الدعوة لنادي قراءة يظهر في المحادثة، مع ملف PNG للهاتف وملف PDF بمقاس A4 للطباعة" /><br/><b>«صمّم ملصقًا لنادي القراءة في عطلة نهاية هذا الأسبوع»</b><br/><sub>ومعه ملف PDF بمقاس A4 جاهز للطباعة</sub></td>
</tr>
<tr>
<th align="center">📞 الرد على المكالمات وإجراؤها</th>
<th align="center">🗂️ بيانات الهاتف</th>
<th align="center">⏰ الأتمتة</th>
</tr>
<tr>
<td align="center" valign="top"><img src="../media/readme/phone-auto-answer.webp" width="220" alt="تبويب «الرد» في «مكالمات الذكاء الاصطناعي»: الرد التلقائي في وضع الاستعداد، مع إعدادات لمن يُرد عليه، ومدة الانتظار، ومن ترد عليهم بنفسك دائمًا، والتحية، والتعليمات الموجهة للذكاء الاصطناعي" /><br/><b>يرد على المكالمات نيابةً عنك ويجري مكالمات لإنجاز الأمور</b><br/><sub>وبعد إنهاء المكالمة تحصل على ملخص وقائمة مهام</sub></td>
<td align="center" valign="top"><img src="../media/readme/data-app-usage.webp" width="220" alt="عند سؤاله عن التطبيقات الأكثر استخدامًا في آخر 7 أيام، يقرأ Mika إحصاءات الاستخدام في الهاتف مباشرة ويرتّبها في ثوانٍ" /><br/><b>«ما التطبيقات التي استخدمتها أكثر في آخر 7 أيام؟»</b><br/><sub>دون فتح أي تطبيق، والترتيب جاهز في ثوانٍ</sub></td>
<td align="center" valign="top"><img src="../media/readme/auto-daily-issues.webp" width="220" alt="قل «كل صباح في الثامنة، تحقق من الـ issues الجديدة في wangzan101/Mika على GitHub، واستخرج الأخطاء ورتّبها»؛ يتفق Mika معك على قواعد الترتيب ويؤكد مهمة مجدولة تعمل يوميًا في الساعة 08:00" /><br/><b>«كل يوم في الثامنة، تحقق من الـ issues الجديدة ورتّب الأخطاء»</b><br/><sub>ينشئ مهمة مجدولة تعمل في موعدها</sub></td>
</tr>
</table>

يمكنك أيضًا أن تقول:

- **التطبيقات**: «لخّص ما تحدثت عنه المجموعة اليوم»؛ اجعل Mika «المساعد الرقمي الافتراضي» واضغط مطولًا على زر التشغيل لاستدعائه مع الشاشة الحالية <sub>(يعمل مع أي تطبيق، بلا root ودون تكامل خاص بكل تطبيق؛ أما تسجيل الدخول ورموز التحقق والدفع فتُترك لك)</sub>
- **الويب**: «اطّلع على آراء الناس في هذه السماعات ولخّص المزايا والعيوب»، «نزّل ملف PDF لهذه الورقة البحثية وترجمه إلى العربية» <sub>(متصفح مدمج بمستوى متصفحات الحاسوب يبقيك مسجّل الدخول، وينزّل الملفات ويرفعها)</sub>
- **الملفات**: «حوّل هذا التسجيل الصوتي إلى نص واجعله محضر اجتماع»، «اجمع الجداول الموجودة في لقطات الشاشة هذه في جدول Excel واحد» <sub>(لكل محادثة بيئة Linux معزولة تشغّل Python و Node و shell)</sub>
- **الإنشاء**: أرسل صورة وقل «غيّر الخلفية إلى شاطئ»؛ «اصنع فيديو مدته 5 ثوانٍ من هذه الصورة» <sub>(الصور عبر OpenAI أو Gemini، والفيديو عبر Volcengine Ark Seedance أو OpenAI، وكلها بمفتاحك الخاص)</sub>
- **المكالمات**: «اتصل بفني الصيانة واسأله في أي ساعة يمكنه أن يأتي غدًا لإصلاح المكيّف»؛ وبعد المكالمة، يصوغ لك رسالة متابعة <sub>(الوضع القياسي: التعرّف على الكلام ← نموذج الدردشة لديك ← تحويل النص إلى كلام، مع أي نماذج؛ أو الوضع الفوري عبر OpenAI Realtime أو Volcengine Ark Doubao أو Google Gemini Live)</sub>
- **بيانات الهاتف**: «انقل اجتماع الغد إلى الساعة 4 وأرسل رسالة نصية إلى كل المدعوين»، «ما رمز التحقق الذي وصل قبل قليل؟»، «فعّل وضع عدم الإزعاج وأوقفه غدًا في السابعة»
- **الأتمتة**: «سجّل حضوري اليومي في تطبيقات التسوق هذه، وكرّر ذلك كل يوم في الثامنة من الآن فصاعدًا»، «أخبرني عندما ينخفض سعر هذا بأكثر من 50 دولارًا»
- **التطبيقات المصغّرة**: «اصنع لي متتبّعًا لشرب الماء»، «كم شربت من الماء هذا الأسبوع؟» <sub>(أدوات صغيرة يبنيها Mika في الدردشة، لكل منها بياناتها وشاشتها؛ ويمكن للمهام المجدولة والتذكيرات أن تسجّل فيها أيضًا)</sub>

## استدعِه من أي مكان

<table>
<tr>
<td align="center" width="26%"><img src="../media/readme/remote-wechat.webp" width="180" alt="في WeChat، أرسل إلى Mika «تحقق من عدد نجوم wangzan101/Mika على GitHub وأرسل لي لقطة شاشة»؛ يتحقق Mika في الخلفية ويعيد النص ولقطة الشاشة إلى WeChat" /><br/><b>خارج المنزل؟ أرسل سطرًا واحدًا في WeChat</b><br/><sub>تعود النتائج إلى WeChat؛ ويعمل Feishu أيضًا</sub></td>
<td align="center" width="74%"><img src="../media/readme/remote-computer.webp" width="700" alt="على اليسار، يسلّم Claude على الحاسوب مهمة بجملة واحدة؛ وعلى اليمين، يفتح Mika على الهاتف مخطط مبيعات سيارات SUV على شاشته الخلفية، وتعود النتيجة إلى الحاسوب" /><br/><b>يمكن لوكلاء الذكاء الاصطناعي على حاسوبك أن يسلّموه المهام</b><br/><sub>جملة واحدة في Claude Code أو Codex وتُنجز المهمة على الهاتف (<a href="../computer.en.md">استخدام Mika من الحاسوب</a>)</sub></td>
</tr>
</table>

<table>
<tr>
<th colspan="2" align="center">🤖 Any AI product can call Mika</th>
</tr>
<tr>
<td align="center" valign="top" width="50%"><img src="../media/readme/remote-doubao.webp" width="360" alt="In Doubao, say &quot;use Mika MCP, open Settings and look up this phone's model&quot;; Mika opens Settings in the background and replies with the model, system, chip, memory and storage" /><br/><b>Doubao</b><br/><sub>"Open Settings and tell me this phone's model"</sub></td>
<td align="center" valign="top" width="50%"><img src="../media/readme/remote-workbuddy.webp" width="360" alt="In WorkBuddy, say &quot;use Mika MCP to open Xiaohongshu and see what's there&quot;; Mika opens the app and lists the posts on the feed" /><br/><b>WorkBuddy</b><br/><sub>"Open Xiaohongshu and see what's there"</sub></td>
</tr>
<tr>
<td align="center" valign="top" width="50%"><img src="../media/readme/remote-today.webp" width="180" alt="In Today, say &quot;open the first three jobs and just say hi&quot;; Mika opens each job on the app, greets the recruiter and moves on, then reports all three as delivered" /><br/><b>Today</b><br/><sub>"Open the first three jobs and say hi"</sub></td>
<td align="center" valign="top" width="50%"><img src="../media/readme/remote-manus.webp" width="180" alt="In Manus, ask to send a message to a test group; Mika opens WeChat, finds the group, sends the message and confirms it appeared" /><br/><b>Manus</b><br/><sub>"Send a message to the test group on WeChat"</sub></td>
</tr>
</table>

| من أين | كيف |
|---|---|
| **الكبسولة العائمة** | في أي تطبيق، انقر على الكبسولة واختر **اسأل عن هذه الشاشة** لترسل إليه ما تنظر إليه: «كيف أرد؟»، «احفظ هذه الأماكن»؛ ويمكنك أيضًا الكتابة أو التحدث |
| **الضغط المطوّل على زر التشغيل** | بعد جعل Mika «المساعد الرقمي الافتراضي»، اضغط مطولًا لاستدعائه مع إرفاق الشاشة الحالية |
| **المكالمات الهاتفية** | يرد على المكالمات ويجريها نيابةً عنك، ثم يكتب ملخصًا ورسائل متابعة |

## ابدأ في ثلاث خطوات

1. **التثبيت**: نزّل ملف APK من [صفحة الإصدارات (Releases)](https://github.com/wangzan101/Mika/releases/latest).
2. **ربط نموذج**: في الإعدادات › النموذج، أدخل مفتاح API، أو سجّل الدخول ببساطة بحساب ChatGPT أو xAI أو OpenRouter ([النماذج وتسجيل الدخول](../models.en.md)). تُحتسب تكلفة النماذج بأسعار مزوّدها؛ أما Mika نفسه فمجاني.
3. **للتحكم في تطبيقات الهاتف**: اتبع معالج «إعداد التحكم بالهاتف» في الإعدادات، واقرن «تصحيح الأخطاء اللاسلكي» على الهاتف مرة واحدة ([دليل الإعداد](../setup-guide.en.md)). تخطَّ هذه الخطوة إن كنت تريد المحادثة والويب والملفات فقط.

ثم جرّب أن تقول: «اضبط منبهين غدًا صباحًا على 9:40 و 10:00».

> 💡 هل لديك حاسوب قريب؟ أرسل هذه الرسالة إلى وكيل الذكاء الاصطناعي عليه وسيُعدّ كل شيء نيابةً عنك:<br/>
> `Follow https://github.com/wangzan101/Mika/blob/main/docs/install-with-agent.en.md to install Mika on the Android phone connected over USB.`

## والمزيد

<table>
<tr>
<td align="center" width="25%"><img src="../media/readme/skip-splash-ad.webp" width="150" alt="يُتخطّى إعلان شاشة البدء تلقائيًا" /><br/><sub>إعلانات شاشة البدء تُتخطّى في لمح البصر</sub></td>
<td align="center" width="25%"><img src="../media/readme/ask-screen-reply.webp" width="150" alt="تصل رسالة نصية؛ انقر على الكبسولة واختر «اسأل عن هذه الشاشة»: «كيف أرد؟»، فيقترح Mika ردودًا لعدة حالات" /><br/><sub>اسأل عن هذه الشاشة: «كيف أرد؟»</sub></td>
<td align="center" width="25%"><img src="../media/readme/teach-skill.webp" width="150" alt="تعليم Mika البحث عن ترتيب مبيعات سيارات SUV في تطبيق للسيارات؛ وبعد عرض واحد يحوّل الخطوات إلى مهارة" /><br/><sub>أرِه مرة واحدة فيتعلّم</sub></td>
<td align="center" width="25%"><img src="../media/readme/memory-preference.webp" width="150" alt="قل «من الآن فصاعدًا، ثلج أقل في قهوتي دائمًا» فيظهر تفضيل جديد في صفحة الذاكرة" /><br/><sub>قلها مرة، ويتذكرها إلى الأبد</sub></td>
</tr>
</table>

- **تحدّث إليه أثناء العمل**: أضف أو صحّح أو أوقف في أي وقت أثناء تنفيذ المهمة؛ وبعد الإيقاف قل «تابِع» فيكمل من حيث توقف.
- **المهام المحفوظة والمتعددة الخطوات**: احفظ ما تقوله كثيرًا في قوالب فيها فراغات تملؤها؛ واربط عدة خطوات معًا لينفذها بالترتيب.
- **اضغط مطولًا للتحدث**: التعرّف على الكلام المدمج في الهاتف، أو أكثر من اثني عشر مزوّدًا لخدمات الكلام، أو حزمة صوتية تعمل دون اتصال.
- **الإضافات**: خوادم MCP ‏(Notion و GitHub وغيرها، مع إعداد موجَّه) والإضافات البرمجية (plugins)؛ وبوت Feishu ‏([Feishu](../feishu.en.md)).
- **شاهد كل خطوة**: أعد عرض ما نقر عليه وما كتبه في كل خطوة؛ واطّلع على استهلاك الرموز (tokens) حسب اليوم وحسب المزوّد.

يعمل Mika افتراضيًا في **الوضع المستقل** وينجز كل شيء مباشرة؛ وإذا أوقفته من الإعدادات › التحكم بالهاتف فسيرجع إليك قبل الدفع أو الاتصال أو إلغاء تثبيت التطبيقات وإعادة ضبطها ([ما يسألك عنه Mika أولًا](../modes.en.md)). ولتفاصيل كل ميزة، راجع [الميزات بالتفصيل](../features.en.md).

<details>
<summary>التطبيقات والمواقع التي يملك Mika معرفة مدمجة باستخدامها (وما ليس في القائمة يعمل أيضًا)</summary>

القائمة الكاملة موجودة في قسم [And more](../../README.md#and-more) من ملف README الإنجليزي، وتتحدّث تلقائيًا كلما تغيّرت المعرفة المدمجة.

</details>

<details>
<summary>مزوّدو النماذج المدعومون</summary>

القائمة الكاملة للمزوّدين المُعدّين مسبقًا، وأنواع واجهات API التي يتصل بها خيار «مخصص»، موجودة في قسم [And more](../../README.md#and-more) من ملف README الإنجليزي، وتتحدّث تلقائيًا من الشيفرة المصدرية.

ويمكنك أيضًا الاستغناء عن المفتاح وتسجيل الدخول بحساب ChatGPT ‏(Plus / Pro) أو xAI / Grok أو OpenRouter. خطوات إضافة نموذج، وما ينبغي معرفته عن كل طريقة لتسجيل الدخول، موجودة في [النماذج وتسجيل الدخول](../models.en.md).

</details>

## الهواتف المدعومة

تعمل المحادثة والويب والملفات بدءًا من Android 10؛ ويتطلب التحكم في التطبيقات Android 12، و**يُنصح بـ Android 14 أو أحدث**. لست متأكدًا من أن هاتفك مناسب؟ شغّل الإعدادات › التحكم بالهاتف › **فحص التوافق الذاتي**: يستغرق نحو دقيقة، ويمكنك [إرسال النتائج إلينا](https://github.com/wangzan101/Mika/issues/new?template=device-report.yml) بنقرة واحدة.

<details>
<summary>المتطلبات بالتفصيل</summary>

| | المتطلب |
|---|---|
| المحادثة، الويب، الملفات | Android 10 أو أحدث |
| التحكم في تطبيقات الهاتف | Android 12 أو أحدث؛ **يُنصح بـ Android 14 أو أحدث** (للشاشة الخلفية تركيزها الخاص، فلا تعيق كتابتك على الشاشة الرئيسية، ويمكن تشغيل مهام من محادثات مختلفة في الوقت نفسه) |
| بيئة Linux المعزولة | الأجهزة بمعمارية arm64 |
| مكالمات الذكاء الاصطناعي | تعتمد على صوت المكالمات في الهاتف؛ في عدد قليل من الطرازات لا يسمع الطرف الآخر الذكاء الاصطناعي |

</details>

## الخصوصية والأمان

- **لا يوجد خادم لـ Mika**: ما تقوله وما يظهر على شاشتك لا يذهب إلا إلى مزوّد النموذج الذي أعددته؛ وتُخزَّن مفاتيح API مشفّرة على الهاتف، وتبقى الذكريات والمحادثات وسجلات التنفيذ على الجهاز (وينقلها النسخ الاحتياطي ونقل البيانات في Android إلى هاتف جديد، من دون المفاتيح)، ولا يتصل التحقق من التحديثات إلا بـ GitHub (وبمرايا التحديث المدرجة في «حول»؛ وهي مفعّلة افتراضيًا ويمكنك تعديلها أو إيقافها).
- لا تحتفظ الذاكرة إلا بالتفضيلات وطرق إنجاز الأمور التي أخبرته بها صراحة، ويمكنك عرضها أو تعديلها أو حذفها؛ ولا تُحفظ كلمات المرور والرموز وأرقام البطاقات إلا إذا طلبت منه تذكّرها.
- قد يخالف التحكم الآلي في تطبيقات ومواقع الجهات الخارجية شروط خدمتها، فاستخدم تقديرك. وفي الأمور المهمة، راجع النتائج ([إخلاء المسؤولية](../disclaimer.en.md)). تطبيقات مثل WeChat لديها أنظمة خاصة لكشف المخاطر، وقد تعرض تحذيرًا أمنيًا أو تقيّد تسجيل الدخول عند تشغيلها آليًا: خفّف الوتيرة وكن حذرًا مع الحسابات المهمة.

<details>
<summary><b>الأسئلة الشائعة</b></summary>

**توقف تصحيح الأخطاء اللاسلكي من تلقاء نفسه؟** يوقفه Android عند تغيير شبكة Wi-Fi أو إعادة التشغيل. وبإذنك، يعيد Mika تشغيله بنفسه؛ وإن ظل الاتصال متعذرًا، فارجع إلى «إعداد التحكم بالهاتف» وأعد الإقران.

**لا أجد تصحيح الأخطاء اللاسلكي في هاتفي؟** بعض أنظمة الهواتف لا تتضمنه. يمكنك بدلًا من ذلك تشغيل «أداة مساعدة الهاتف» من حاسوب عبر USB؛ راجع [دليل الإعداد](../setup-guide.en.md).

**بعض الشاشات لا يمكن قراءتها أو التقاطها؟** صفحات مثل الدفع وإدخال كلمات المرور تمنع لقطات الشاشة، لذا يطلب منك Mika أن تتولى الأمر هناك.

**هل يمكنني استخدام نموذج يعمل على حاسوبي الخاص؟** نعم: اختر «مخصص» كمزوّد وأدخل عنوانه على شبكتك المحلية.

**هل التطبيق متوفر بالعربية؟** نعم. تتوفر واجهة التطبيق بالعربية والإنجليزية والفارسية والصينية المبسطة والصينية التقليدية واليابانية والكورية والإسبانية والبرتغالية والروسية والإندونيسية والتركية والفيتنامية، وتتبع لغة النظام، ويمكن تغييرها من الإعدادات › اللغة والمظهر. المعرفة المدمجة الخاصة بالتطبيقات والمواقع مكتوبة بالصينية، لكن ذلك لا يقيّدك: فالنموذج يقرؤها جيدًا، ويمكنك التحدث إلى Mika بالعربية.

**من أين تأتي التحديثات؟** من [صفحة الإصدارات (Releases)](https://github.com/wangzan101/Mika/releases) في هذا المستودع فقط؛ ويمكنك أيضًا الترقية من داخل التطبيق عبر حول Mika › التحقق من وجود تحديثات.

المزيد من الإجابات في [الأسئلة الشائعة](../faq.en.md).

</details>

## كيف يعمل

تُشغَّل «أداة مساعدة الهاتف» عبر تصحيح الأخطاء اللاسلكي (بإقران لمرة واحدة) وتفتح التطبيقات على شاشة افتراضية منفصلة؛ يقرأ Mika بنية الواجهة، وينظر إلى لقطة شاشة حين لا يكفي ذلك، ويقرر أين ينقر بعد ذلك. التصميم الكامل موجود في [ملاحظات البنية المعمارية](../dev/architecture.md).

<details>
<summary>مخطط</summary>

```mermaid
flowchart LR
    you["ما تقوله"] --> mika["Mika<br/>(على هاتفك)"]
    mika <--> model["مزوّد النموذج الذي تختاره"]
    mika --> screen["الشاشة الخلفية<br/>أداة مساعدة الهاتف + إمكانية الوصول"] --> apps["التطبيقات على الهاتف"]
    mika --> web["المتصفح المدمج"] --> sites["المواقع"]
    mika --> data["بيانات الهاتف<br/>الرسائل، التقويم، جهات الاتصال…"]
    mika --> box["بيئة Linux المعزولة"]
    mika --> call["المكالمات<br/>صوت في الوقت الفعلي"]
```
</details>

## المجتمع والمساهمة

- **التوثيق**: كل الوثائق وترتيب القراءة المقترح موجودة في [فهرس الوثائق](../README.en.md)
- **المجتمع**: انضم إلى [مجموعة الدردشة على X](https://x.com/i/chat/group_join/g2116926829198246025/48B52j5svL)؛ وللتواصل مع المطوّر عبر WeChat، امسح رمز QR داخل التطبيق من حول Mika › التواصل مع المطوّر (واذكر Mika في طلبك)
- **تابع المطوّر**: X ‏[@wangzan101](https://x.com/wangzan101)
- **الإبلاغ عن مشكلة**: [افتح issue](https://github.com/wangzan101/Mika/issues/new/choose)؛ ويمكن لخيار حول Mika › إرسال ملاحظات في التطبيق إرفاق معلومات التشخيص
- **المساهمة**: أسهل بداية هي إضافة معرفة باستخدام تطبيق أو موقع (نص عادي، لا حاجة إلى كتابة شيفرة)؛ والمساهمات البرمجية مرحَّب بها أيضًا، راجع [دليل المساهمة](../../.github/CONTRIBUTING.md)

<p align="center"><a href="https://github.com/wangzan101/Mika"><picture><source media="(prefers-color-scheme: dark)" srcset="../media/readme/star-card.ar.dark.svg" /><img src="../media/readme/star-card.ar.light.svg" width="640" alt="إن وفّر عليك Mika وقتًا، فامنحه نجمة — فهذا يساعد مزيدًا من الناس على اكتشافه." /></picture></a></p>

## سجل النجوم

<a href="https://star-history.com/#wangzan101/Mika&Date">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/svg?repos=wangzan101/Mika&type=Date&theme=dark&v=20261125-2135" />
    <img alt="مخطط سجل النجوم" src="https://api.star-history.com/svg?repos=wangzan101/Mika&type=Date&v=20261125-2135" width="600" />
  </picture>
</a>

## المساهمون

شكرًا لكل من ساعد في بناء Mika:

<a href="https://github.com/wangzan101/Mika/graphs/contributors">
  <img src="https://contrib.rocks/image?repo=wangzan101/Mika&max=100&columns=12" alt="المساهمون" />
</a>

## الترخيص

[Apache-2.0](../../LICENSE) · [NOTICE](../../NOTICE) · [مكوّنات الجهات الخارجية](../../licenses/THIRD_PARTY_NOTICES.md)

</div>
