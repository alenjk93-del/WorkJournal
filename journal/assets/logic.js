/* Журнал работ — чистая логика расчётов (без DOM), тестируется в Node.
   Модель: data = { objects: [ {id,address,customer,intermediary,
     works: [ {id,title,type,desc,partner,sum,closed,closedDate,
       days: [ {id,date,start,end} ] } ] } ], settings:{theme} }
   Время дня: start/end — "HH:MM", date — "YYYY-MM-DD".
   Сумма работы (sum) вносится в конце; прибыль — только на пользователя. */
(function (root) {
  'use strict';

  function toMin(t) {
    if (!t) return null;
    var p = String(t).split(':');
    if (p.length < 2) return null;
    var h = parseInt(p[0], 10), m = parseInt(p[1], 10);
    if (isNaN(h) || isNaN(m)) return null;
    return h * 60 + m;
  }

  // Длительность одного дня в минутах. Если конец раньше начала — считаем через полночь.
  function dayMinutes(day) {
    if (!day) return 0;
    var s = toMin(day.start), e = toMin(day.end);
    if (s === null || e === null) return 0;
    var d = e - s;
    if (d < 0) d += 24 * 60;
    return d;
  }

  function workMinutes(work) {
    if (!work || !work.days) return 0;
    return work.days.reduce(function (a, d) { return a + dayMinutes(d); }, 0);
  }

  function workDaysCount(work) {
    if (!work || !work.days) return 0;
    return work.days.filter(function (d) { return d.date; }).length;
  }

  // Ставки закрытой работы: на одного (пользователя), без деления.
  function workRates(work) {
    var mins = workMinutes(work), days = workDaysCount(work);
    var sum = (work && typeof work.sum === 'number' && work.sum > 0) ? work.sum : null;
    if (sum === null || mins <= 0) return { sum: sum, minutes: mins, days: days, perHour: null, perDay: null };
    return {
      sum: sum, minutes: mins, days: days,
      perHour: sum / (mins / 60),
      perDay: days > 0 ? sum / days : null
    };
  }

  function objectTotals(obj) {
    var mins = 0, sum = 0, days = 0, closedWorks = 0;
    (obj.works || []).forEach(function (w) {
      mins += workMinutes(w); days += workDaysCount(w);
      if (typeof w.sum === 'number' && w.sum > 0) { sum += w.sum; closedWorks++; }
    });
    return { minutes: mins, days: days, sum: sum, closedWorks: closedWorks,
      perHour: (sum > 0 && mins > 0) ? sum / (mins / 60) : null,
      perDay: (sum > 0 && days > 0) ? sum / days : null };
  }

  // Дата закрытия работы: явная closedDate, иначе последняя дата дня.
  function closeDate(work) {
    if (work.closedDate) return work.closedDate;
    var ds = (work.days || []).map(function (d) { return d.date; }).filter(Boolean).sort();
    return ds.length ? ds[ds.length - 1] : null;
  }

  // Сводка по периодам: ключ "YYYY-MM" или "YYYY".
  function periodSummary(data, mode) {
    var map = {};
    (data.objects || []).forEach(function (o) {
      (o.works || []).forEach(function (w) {
        var mins = workMinutes(w), days = workDaysCount(w);
        var cd = closeDate(w);
        var key = cd ? (mode === 'year' ? cd.slice(0, 4) : cd.slice(0, 7)) : null;
        if (!key) return;
        if (!map[key]) map[key] = { key: key, sum: 0, minutes: 0, days: 0, works: 0, closedWorks: 0 };
        map[key].minutes += mins; map[key].days += days; map[key].works++;
        if (typeof w.sum === 'number' && w.sum > 0) { map[key].sum += w.sum; map[key].closedWorks++; }
      });
    });
    return Object.keys(map).sort().map(function (k) {
      var p = map[k];
      p.perHour = (p.sum > 0 && p.minutes > 0) ? p.sum / (p.minutes / 60) : null;
      p.perDay = (p.sum > 0 && p.days > 0) ? p.sum / p.days : null;
      return p;
    });
  }

  // Средняя ставка пользователя: вся сумма закрытых работ / все их часы.
  function averageRate(data) {
    var sum = 0, mins = 0;
    (data.objects || []).forEach(function (o) {
      (o.works || []).forEach(function (w) {
        if (typeof w.sum === 'number' && w.sum > 0) { sum += w.sum; mins += workMinutes(w); }
      });
    });
    return (sum > 0 && mins > 0) ? sum / (mins / 60) : null;
  }

  // Рейтинг закрытых работ по ₽/час (убывание).
  function rating(data) {
    var rows = [];
    (data.objects || []).forEach(function (o) {
      (o.works || []).forEach(function (w) {
        var r = workRates(w);
        if (r.perHour !== null) rows.push({ object: displayAddress(o), title: w.title, sum: r.sum, minutes: r.minutes, days: r.days, perHour: r.perHour, perDay: r.perDay });
      });
    });
    rows.sort(function (a, b) { return b.perHour - a.perHour; });
    return rows;
  }

  function fmtHM(mins) {
    mins = Math.round(mins || 0);
    var h = Math.floor(mins / 60), m = mins % 60;
    return h + ' ч ' + (m < 10 ? '0' : '') + m + ' мин';
  }

  function fmtMoney(n) {
    if (n === null || n === undefined || isNaN(n)) return '—';
    return Math.round(n).toString().replace(/\B(?=(\d{3})+(?!\d))/g, ' ') + ' ₽';
  }


  // Адрес объекта: все поля необязательные. Собираем из частей, если они есть,
  // иначе — свободный адрес (старые данные 1.0.0), иначе «Без адреса».
  function composeAddress(o) {
    if (!o) return '';
    var parts = [];
    if (o.org) parts.push(o.org);
    if (o.city) parts.push(o.city);
    if (o.street) parts.push(o.street);
    if (o.house) parts.push('д. ' + o.house);
    if (o.building) parts.push('корп. ' + o.building);
    if (o.apartment) parts.push('кв. ' + o.apartment);
    return parts.join(', ');
  }
  function displayAddress(o) {
    var c = composeAddress(o);
    if (c) return c;
    if (o && o.address) return o.address;
    return 'Без адреса';
  }
  // Название работы необязательно: пустое показываем как «Работа N».
  function workTitle(work, idx) {
    if (work && work.title && String(work.title).trim()) return work.title;
    return 'Работа ' + ((idx || 0) + 1);
  }

  // Выборочное удаление (1.1.2): удаляем ровно одну позицию по id, остальные не трогаем.
  // Если удаляемое связано с текущей идущей работой (data.running) — running сбрасывается,
  // чтобы «Сегодня» не ссылалось на удалённое. Возвращаем удалённое или null, если id нет.
  function deleteObject(data, objectId) {
    if (!data || !data.objects) return null;
    var idx = -1;
    for (var i = 0; i < data.objects.length; i++) if (data.objects[i].id === objectId) { idx = i; break; }
    if (idx < 0) return null;
    var removed = data.objects.splice(idx, 1)[0];
    if (data.running && data.running.objectId === objectId) data.running = null;
    return removed;
  }
  function deleteWork(data, objectId, workId) {
    if (!data || !data.objects) return null;
    var obj = null;
    for (var i = 0; i < data.objects.length; i++) if (data.objects[i].id === objectId) { obj = data.objects[i]; break; }
    if (!obj || !obj.works) return null;
    var idx = -1;
    for (var j = 0; j < obj.works.length; j++) if (obj.works[j].id === workId) { idx = j; break; }
    if (idx < 0) return null;
    var removed = obj.works.splice(idx, 1)[0];
    if (data.running && data.running.objectId === objectId && data.running.workId === workId) data.running = null;
    return removed;
  }
  function deleteDay(data, objectId, workId, dayId) {
    if (!data || !data.objects) return null;
    var obj = null, work = null;
    for (var i = 0; i < data.objects.length; i++) if (data.objects[i].id === objectId) { obj = data.objects[i]; break; }
    if (!obj || !obj.works) return null;
    for (var j = 0; j < obj.works.length; j++) if (obj.works[j].id === workId) { work = obj.works[j]; break; }
    if (!work || !work.days) return null;
    var idx = -1;
    for (var k = 0; k < work.days.length; k++) if (work.days[k].id === dayId) { idx = k; break; }
    if (idx < 0) return null;
    return work.days.splice(idx, 1)[0];
  }


  // Сводка журнала целиком (для каталога и просмотра чужих журналов).
  function catalogStats(data) {
    var objects = 0, works = 0, days = 0, sum = 0, minutes = 0, closed = 0;
    (data && data.objects || []).forEach(function (o) {
      objects++;
      (o.works || []).forEach(function (w) {
        works++; days += workDaysCount(w); minutes += workMinutes(w);
        if (typeof w.sum === 'number' && w.sum > 0) { sum += w.sum; closed++; }
      });
    });
    return { objects: objects, works: works, days: days, sum: sum, minutes: minutes, closedWorks: closed,
      perHour: (sum > 0 && minutes > 0) ? sum / (minutes / 60) : null };
  }

  var api = { toMin: toMin, dayMinutes: dayMinutes, workMinutes: workMinutes, workDaysCount: workDaysCount,
    workRates: workRates, objectTotals: objectTotals, closeDate: closeDate, periodSummary: periodSummary,
    averageRate: averageRate, rating: rating, fmtHM: fmtHM, fmtMoney: fmtMoney,
    composeAddress: composeAddress, displayAddress: displayAddress, workTitle: workTitle,
    deleteObject: deleteObject, deleteWork: deleteWork, deleteDay: deleteDay, catalogStats: catalogStats };
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  root.JournalLogic = api;
})(typeof window !== 'undefined' ? window : globalThis);
