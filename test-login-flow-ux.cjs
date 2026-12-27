const fs=require('fs'); const s=fs.readFileSync(__dirname+'/index.html','utf8');
const checks=[
 ['single local vault gate',s.includes('const isPro = () => false') && s.includes('function kcVaultGate()')],
 ['explicit password and recovery choices',s.includes("L('كلمة المرور', 'Password')") && s.includes("L('مفتاح الاسترداد', 'Recovery key')")],
 ['recovery method preserved during unlock',s.includes("kcVaultMethod=accessMode;")],
 ['new password confirmation',s.includes("L('تأكيد كلمة المرور', 'Confirm password')") && s.includes('secret!==confirmInput.value')],
 ['minimum length applies only to new vault',s.includes('if (isCreate && secret.length<12)')],
 ['clear no-data-loss failure message',s.includes('لم يتم تغيير بياناتك.')],
 ['version incremented',s.includes("5.6.4 beta — Sprint 12.2")],
 ['no separate account creation UI',!s.slice(s.indexOf('function kcVaultGate()'),s.indexOf('function kcVaultGateFinish()')).includes("اسم المستخدم") && !s.slice(s.indexOf('function kcVaultGate()'),s.indexOf('function kcVaultGateFinish()')).includes("إنشاء حساب جديد")]
]; let fail=0; for(const [n,ok] of checks){console.log((ok?'PASS ':'FAIL ')+n); if(!ok)fail++;} console.log(`${checks.length-fail}/${checks.length} passed`); process.exit(fail?1:0);
