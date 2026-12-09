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
// selective delete (1.1.2)
const dd = {running:{objectId:'o2',workId:'w3',date:'2026-11-30',start:'09:00'}, objects:[
  {id:'o1',address:'A',works:[{id:'w1',title:'W1',days:[{id:'d1',date:'2026-11-01',start:'09:00',end:'10:00'},{id:'d2',date:'2026-11-02',start:'09:00',end:'11:00'}]},{id:'w2',title:'W2',days:[]}]},
  {id:'o2',address:'B',works:[{id:'w3',title:'W3',days:[{id:'d3',date:'2026-11-03',start:'09:00',end:'12:00'}]}]}
]};
eq('del day returns day', L.deleteDay(dd,'o1','w1','d1').id, 'd1');
eq('del day leaves other day', dd.objects[0].works[0].days.length, 1);
eq('del day missing id null', L.deleteDay(dd,'o1','w1','nope'), null);
eq('del work returns work', L.deleteWork(dd,'o1','w2').id, 'w2');
eq('del work leaves other work', dd.objects[0].works.length, 1);
eq('del work missing null', L.deleteWork(dd,'o1','nope'), null);
eq('running kept after unrelated deletes', dd.running.workId, 'w3');
eq('del running work clears running', (L.deleteWork(dd,'o2','w3'), dd.running), null);
eq('del object returns object', L.deleteObject(dd,'o1').id, 'o1');
eq('del object leaves other object', dd.objects.length, 1);
eq('del object missing null', L.deleteObject(dd,'nope'), null);
eq('del object on empty null', L.deleteObject({objects:[]},'x'), null);

// catalogStats (1.2.0)
const cs = L.catalogStats(data);
eq('cat objects', cs.objects, 2);
eq('cat works', cs.works, 3);
eq('cat sum', cs.sum, 48950+6500);
eq('cat closed', cs.closedWorks, 2);
eq('cat empty', L.catalogStats({objects:[]}).sum, 0);

// grouping by date + search/filters (1.3.0)
const gdata = [
  {id:'g1', address:'Яндекс Лавка, Рязань, Тимуровцев, д. 5', customer:'Сергей', works:[
    {id:'gw1', title:'Сантехника чистовая', type:'Основной', sum:null, days:[
      {id:'gd1', date:'2026-11-30', start:'09:12', end:'13:15'},
      {id:'gd2', date:'2026-11-29', start:'09:00', end:'10:00'}]}]},
  {id:'g2', city:'Рязань', street:'Березовая', house:'5', customer:'Иван', works:[
    {id:'gw2', title:'Канализация', type:'Основной', sum:48950, days:[
      {id:'gd3', date:'2026-11-30', start:'14:00', end:'18:00'}]}]},
  {id:'g3', address:'Без дней', createdDate:'2026-11-28', works:[]},
  {id:'g4', address:'Пустой', works:[]}
];
eq('objectDates g1', L.objectDates(gdata[0]).join(','), '2026-11-29,2026-11-30');
eq('objectDates created fallback', L.objectDates(gdata[2]).join(','), '2026-11-28');
eq('objectDates none', L.objectDates(gdata[3]).length, 0);
eq('objectLastDate g1', L.objectLastDate(gdata[0]), '2026-11-30');
eq('minutes on 2026-11-30 g1', L.objectMinutesOnDate(gdata[0], '2026-11-30'), 243);
eq('minutes on other date g1', L.objectMinutesOnDate(gdata[0], '2026-01-01'), 0);
const groups = L.groupObjectsByDate(gdata);
eq('groups count', groups.length, 4); // 11-30, 11-29, 11-28, ''
eq('group newest first', groups[0].date, '2026-11-30');
eq('group 11-30 has 2 objects', groups[0].objects.length, 2);
eq('group 11-29 has g1', groups[1].objects[0].id, 'g1');
eq('group nodate last', groups[3].date, '');
eq('group nodate has g4', groups[3].objects[0].id, 'g4');
eq('search by customer', L.matchesQuery(gdata[0], 'сергей'), true);
eq('search by work title', L.matchesQuery(gdata[1], 'канализация'), true);
eq('search two words AND', L.matchesQuery(gdata[0], 'рязань сергей'), true);
eq('search two words one missing', L.matchesQuery(gdata[0], 'рязань иван'), false);
eq('search empty matches', L.matchesQuery(gdata[0], ''), true);
eq('filter query', L.filterObjects(gdata, {query:'рязань'}).length, 2);
eq('filter sum none', L.filterObjects(gdata, {sumMode:'none'}).length, 3);
eq('filter sum with', L.filterObjects(gdata, {sumMode:'with'}).length, 1);
eq('filter sum 10-50k', L.filterObjects(gdata, {sumMode:'b10000_50000'}).length, 1);
eq('filter sum gt50k', L.filterObjects(gdata, {sumMode:'gt50000'}).length, 0);
eq('filter time none', L.filterObjects(gdata, {timeMode:'none'}).length, 2);
eq('filter time 1-8h', L.filterObjects(gdata, {timeMode:'b60_480'}).length, 2);
eq('filter time gt8h', L.filterObjects(gdata, {timeMode:'gt480'}).length, 0);
eq('sort sumDesc first', L.filterObjects(gdata, {sort:'sumDesc'})[0].id, 'g2');
eq('sort minutesDesc first', L.filterObjects(gdata, {sort:'minutesDesc'})[0].id, 'g1');
eq('sort date first is newest', L.filterObjects(gdata, {sort:'date'})[0].id, 'g1');
eq('filter empty input', L.filterObjects([], {query:'x'}).length, 0);

// lastStop cleared by deletes (1.4.0, «Продолжить работу»)
const ls1 = {lastStop:{objectId:'o1',workId:'w1',dayId:'d1'}, objects:[{id:'o1',works:[{id:'w1',days:[{id:'d1',date:'2026-11-30',start:'09:00',end:'13:00'}]}]}]};
L.deleteDay(ls1,'o1','w1','d1'); eq('del stopped day clears lastStop', ls1.lastStop, null);
const ls2 = {lastStop:{objectId:'o1',workId:'w1',dayId:'d1'}, objects:[{id:'o1',works:[{id:'w1',days:[]},{id:'w2',days:[]}]}]};
L.deleteWork(ls2,'o1','w2'); eq('del other work keeps lastStop', ls2.lastStop.dayId, 'd1');
L.deleteWork(ls2,'o1','w1'); eq('del stopped work clears lastStop', ls2.lastStop, null);
const ls3 = {lastStop:{objectId:'o1',workId:'w1',dayId:'d1'}, objects:[{id:'o1',works:[]},{id:'o2',works:[]}]};
L.deleteObject(ls3,'o2'); eq('del other object keeps lastStop', ls3.lastStop.dayId, 'd1');
L.deleteObject(ls3,'o1'); eq('del stopped object clears lastStop', ls3.lastStop, null);
// calendarGroups + periodWorkedDays (1.8.0): пустые дни и выходные
eq('addDays month back', L.addDays('2026-12-01', -1), '2026-11-30');
eq('addDays year fwd', L.addDays('2026-12-31', 1), '2027-01-01');
const cal = {objects:[{id:'c1',works:[{id:'cw1',days:[
  {date:'2026-11-30',start:'09:00',end:'17:00'},{date:'2026-12-01',start:'09:00',end:'17:00'},
  {date:'2026-12-02',start:'09:00',end:'17:00'},{date:'2026-12-03',start:'09:00',end:'17:00'},
  {date:'2026-12-04',start:'09:00',end:'17:00'},{date:'2026-12-07',start:'09:00',end:'17:00'}]}]}]};
const cg = L.calendarGroups(cal.objects, '2026-12-09');
eq('calendar groups count', cg.length, 10); // 30.11..09.12 каждый день
eq('calendar newest first', cg[0].date, '2026-12-09');
eq('calendar today empty', cg[0].objects.length, 0);
eq('calendar weekend empty', cg.find(g=>g.date==='2026-12-05').objects.length, 0);
eq('calendar worked day has object', cg.find(g=>g.date==='2026-12-07').objects.length, 1);
eq('calendar oldest last', cg[cg.length-1].date, '2026-11-30');
const cg2 = L.calendarGroups(cal.objects, null);
eq('calendar no end = last work date', cg2[0].date, '2026-12-07');
eq('calendar no end count', cg2.length, 8);
const pwdDec = L.periodWorkedDays(cal, 'month', '2026-12', '2026-12-09');
eq('dec worked days', pwdDec.worked, 5);
eq('dec off days', pwdDec.off, 4); // 05,06,08,09
const pwdNov = L.periodWorkedDays(cal, 'month', '2026-11', '2026-12-09');
eq('nov worked days', pwdNov.worked, 1);
eq('nov off days clamped to journal start', pwdNov.off, 0);
const pwdYear = L.periodWorkedDays(cal, 'year', '2026', '2026-12-09');
eq('year worked days', pwdYear.worked, 6);
eq('year off days', pwdYear.off, 4);
console.log(`TESTS ${pass}/${pass+fail} passed`);
process.exit(fail ? 1 : 0);
