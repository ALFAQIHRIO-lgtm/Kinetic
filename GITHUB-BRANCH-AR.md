# رفع Sprint 12 إلى فرع مستقل

المستودع المستقر `main` وإصدار `5.2.2` يجب أن يبقيا دون تغيير.

بعد إتاحة ربط GitHub أو من جهازك داخل نسخة محلية من المستودع:

```bash
git switch main
git pull --ff-only
git switch -c sprint-12
# انسخ ملفات هذه الحزمة إلى جذر المشروع، ثم راجع التغييرات

git status
git add index.html manifest.webmanifest sw.js icon-192.png icon-512.png apple-touch-icon-180.png README-AR.md SPRINT-12-CHANGELOG-AR.md test-sprint-12-fixes.cjs
git commit -m "Fix Sprint 12 migration rollback, local auth, and PWA icons"
git push -u origin sprint-12
```

**ممنوع:** `git push origin main` أو الدمج إلى `main` قبل المراجعة والاختبار والموافقة.

لم تنفذ هذه البيئة اتصال GitHub أو إنشاء الفرع أو push؛ هذا الملف يشرح الخطوات المطلوبة فقط.
