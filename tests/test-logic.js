const L = require('../journal/assets/logic.js');
let pass = 0, fail = 0;
function eq(name, got, want) {
  const ok = (typeof want === 'number' && typeof got === 'number') ? Math.abs(got - want) < 0.01 : got === want;
  if (ok) { pass++; } else { fail++; console.log('FAIL', name, 'got', got, 'want', want); }
}
// dayMinutes
eq('day 09:00-17:30', L.dayMinutes({start:'09:00',end:'17:30'}), 510);
eq('day empty', L.dayMinutes({start:'',end:''}), 0);
eq('day overnight', L.dayMinutes({start:'22:00',end:'01:00'}), 180);
eq('day null', L.dayMinutes(null), 0);
const w1 = {title:'Канализация', sum:48950, days:[{date:'2025-07-25',start:'15:00',end:'18:00'},{date:'2025-07-28',start:'09:05',end:'18:40'},{date:'2025-07-29',start:'09:35',end:'19:00'},{date:'2025-07-30',start:'09:10',end:'10:50'}]};
eq('work minutes', L.workMinutes(w1), 180+575+565+100);
eq('work days', L.workDaysCount(w1), 4);
const r1 = L.workRates(w1);
eq('perHour', r1.perHour, 48950/((180+575+565+100)/60));
eq('perDay', r1.perDay, 48950/4);
const wOpen = {title:'Открытая', sum:null, days:[{date:'2026-03-24',start:'09:00',end:'18:00'}]};
eq('open perHour null', L.workRates(wOpen).perHour, null);
const data = {objects:[
  {address:'Велье 72', works:[w1, wOpen]},
  {address:'Вилланд 148', works:[{title:'Дымоход', sum:6500, closedDate:'2025-05-27', days:[{date:'2025-05-27',start:'13:15',end:'13:45'}]}]}
]};
eq('avg rate', L.averageRate(data), (48950+6500)/(((180+575+565+100)+30)/60));
eq('object sum', L.objectTotals(data.objects[0]).sum, 48950);
eq('object closed', L.objectTotals(data.objects[0]).closedWorks, 1);
const months = L.periodSummary(data,'month');
eq('months count', months.length, 3); // 2025-07 (w1), 2026-03 (open), 2025-05
const jul = months.find(m=>m.key==='2025-07');
eq('jul sum', jul.sum, 48950);
const years = L.periodSummary(data,'year');
eq('years count', years.length, 2);
const rat = L.rating(data);
eq('rating len', rat.length, 2);
eq('rating top', rat[0].title, 'Дымоход'); // 6500/0.5h = 13000 > w1 rate
eq('rating top rate', rat[0].perHour, 13000);
eq('fmtHM', L.fmtHM(1420), '23 ч 40 мин');
eq('fmtMoney', L.fmtMoney(48950), '48 950 ₽');
eq('fmtMoney null', L.fmtMoney(null), '—');
eq('empty avg', L.averageRate({objects:[]}), null);
eq('empty months', L.periodSummary({objects:[]},'month').length, 0);

// address helpers (1.1.0)
eq('compose full', L.composeAddress({city:'Рязань',street:'Березовая',house:'5',building:'1',apartment:'472'}), 'Рязань, Березовая, д. 5, корп. 1, кв. 472');
eq('compose org only', L.composeAddress({org:'ООО Ромашка'}), 'ООО Ромашка');
eq('compose empty', L.composeAddress({}), '');
eq('display fallback old', L.displayAddress({address:'Велье 72'}), 'Велье 72');
eq('display none', L.displayAddress({}), 'Без адреса');
eq('workTitle empty', L.workTitle({title:''},1), 'Работа 2');
eq('workTitle set', L.workTitle({title:'Канализация'},0), 'Канализация');
console.log(`TESTS ${pass}/${pass+fail} passed`);
process.exit(fail ? 1 : 0);
