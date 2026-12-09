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
    if (data.lastStop && data.lastStop.objectId === objectId) data.lastStop = null;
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
    if (data.lastStop && data.lastStop.objectId === objectId && data.lastStop.workId === workId) data.lastStop = null;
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
    var removed = work.days.splice(idx, 1)[0];
    if (data.lastStop && data.lastStop.dayId === dayId) data.lastStop = null;
    return removed;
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

  // Даты объекта (1.3.0): все даты дней его работ; если дней нет —
  // дата создания объекта (createdDate, ставится при создании с 1.3.0).
  function objectDates(obj) {
    var seen = {}, out = [];
    (obj && obj.works || []).forEach(function (w) {
      (w.days || []).forEach(function (d) {
        if (d.date && !seen[d.date]) { seen[d.date] = 1; out.push(d.date); }
      });
    });
    out.sort();
    if (!out.length && obj && obj.createdDate) out.push(obj.createdDate);
    return out;
  }
  function objectLastDate(obj) {
    var ds = objectDates(obj);
    return ds.length ? ds[ds.length - 1] : '';
  }
  // Минуты объекта именно в указанную дату (для заголовка группы по дате).
  function objectMinutesOnDate(obj, date) {
    var mins = 0;
    (obj && obj.works || []).forEach(function (w) {
      (w.days || []).forEach(function (d) { if (d.date === date) mins += dayMinutes(d); });
    });
    return mins;
  }
  // Группировка объектов по датам посещения (1.3.0), как записи в журнале:
  // объект попадает под каждую дату, в которую на нём работали;
  // группы — новые сверху, объекты без даты — последней группой (date '').
  function groupObjectsByDate(objects) {
    var map = {}, order = [];
    (objects || []).forEach(function (o) {
      var ds = objectDates(o);
      if (!ds.length) ds = [''];
      ds.forEach(function (d) {
        if (!map[d]) { map[d] = { date: d, objects: [] }; order.push(d); }
        map[d].objects.push(o);
      });
    });
    order.sort(function (a, b) { if (a === b) return 0; if (a === '') return 1; if (b === '') return -1; return a < b ? 1 : -1; });
    return order.map(function (d) { return map[d]; });
  }
  // Сдвиг даты 'YYYY-MM-DD' на n дней (UTC, без сюрпризов часовых поясов).
  function addDays(dateStr, n) {
    var p = String(dateStr).split('-');
    var d = new Date(Date.UTC(+p[0], +p[1] - 1, +p[2] + n));
    function pad(x) { return (x < 10 ? '0' : '') + x; }
    return d.getUTCFullYear() + '-' + pad(d.getUTCMonth() + 1) + '-' + pad(d.getUTCDate());
  }
  // Календарные группы (1.8.0): каждый день подряд от первой даты
  // журнала до endDate (или до последней даты, если endDate не задан
  // или раньше неё), новые сверху. Пустые дни — группы без объектов
  // (в интерфейсе под ними прочерк). Объекты без даты — в конце.
  function calendarGroups(objects, endDate) {
    var groups = groupObjectsByDate(objects);
    var dated = groups.filter(function (g) { return g.date; });
    if (!dated.length) return groups;
    var byDate = {};
    dated.forEach(function (g) { byDate[g.date] = g; });
    var first = dated[dated.length - 1].date;
    var last = dated[0].date;
    if (endDate && endDate > last) last = endDate;
    var out = [];
    for (var d = last; d >= first; d = addDays(d, -1)) {
      out.push(byDate[d] || { date: d, objects: [] });
    }
    return out.concat(groups.filter(function (g) { return !g.date; }));
  }
  // Отработано дней и выходных в периоде (1.8.0): worked — число
  // разных дат с работой в периоде; off — дни периода без работы.
  // Период обрезан: начало — не раньше первой даты журнала, конец —
  // не позже сегодня (будущие дни выходными не считаются).
  function periodWorkedDays(data, mode, key, today) {
    var set = {}, first = '';
    (data.objects || []).forEach(function (o) {
      (o.works || []).forEach(function (w) {
        (w.days || []).forEach(function (d) {
          if (!d.date) return;
          if (!first || d.date < first) first = d.date;
          var k = mode === 'year' ? d.date.slice(0, 4) : d.date.slice(0, 7);
          if (k === key) set[d.date] = 1;
        });
      });
    });
    var worked = Object.keys(set).length;
    var start, end;
    if (mode === 'year') { start = key + '-01-01'; end = key + '-12-31'; }
    else {
      start = key + '-01';
      var y = +key.slice(0, 4), m = +key.slice(5, 7);
      var lastDay = new Date(Date.UTC(y, m, 0)).getUTCDate();
      end = key + '-' + (lastDay < 10 ? '0' : '') + lastDay;
    }
    if (first && first > start) start = first;
    if (today && today < end) end = today;
    var total = 0;
    if (end >= start) {
      var ps = start.split('-'), pe = end.split('-');
      total = Math.round((Date.UTC(+pe[0], +pe[1] - 1, +pe[2]) - Date.UTC(+ps[0], +ps[1] - 1, +ps[2])) / 86400000) + 1;
    }
    return { worked: worked, off: Math.max(0, total - worked) };
  }
  // Текст объекта для поиска по ключевым словам (1.3.0).
  function objectSearchText(obj) {
    if (!obj) return '';
    var parts = [displayAddress(obj), obj.address, obj.org, obj.city, obj.street,
      obj.house, obj.building, obj.apartment, obj.customer, obj.intermediary];
    (obj.works || []).forEach(function (w, wi) {
      parts.push(workTitle(w, wi), w.title, w.type, w.desc, w.partner);
      (w.days || []).forEach(function (d) { parts.push(d.date); });
    });
    return parts.filter(Boolean).join(' ').toLowerCase();
  }
  function matchesQuery(obj, query) {
    var q = String(query || '').trim().toLowerCase();
    if (!q) return true;
    var text = objectSearchText(obj);
    return q.split(/\s+/).every(function (word) { return text.indexOf(word) >= 0; });
  }
  // Фильтры списка объектов (1.3.0): по сумме за объект и по времени на объекте.
  // sumMode: all|none|with|lt10000|b10000_50000|gt50000
  // timeMode: all|none|lt60|b60_480|gt480 (минуты)
  // sort: date|sumDesc|sumAsc|minutesDesc|minutesAsc
  function filterObjects(objects, opts) {
    opts = opts || {};
    var sumMode = opts.sumMode || 'all', timeMode = opts.timeMode || 'all', sort = opts.sort || 'date';
    var rows = (objects || []).filter(function (o) {
      if (!matchesQuery(o, opts.query)) return false;
      var t = objectTotals(o);
      if (sumMode === 'none' && t.sum > 0) return false;
      if (sumMode === 'with' && !(t.sum > 0)) return false;
      if (sumMode === 'lt10000' && !(t.sum > 0 && t.sum < 10000)) return false;
      if (sumMode === 'b10000_50000' && !(t.sum >= 10000 && t.sum <= 50000)) return false;
      if (sumMode === 'gt50000' && !(t.sum > 50000)) return false;
      if (timeMode === 'none' && t.minutes > 0) return false;
      if (timeMode === 'lt60' && !(t.minutes > 0 && t.minutes < 60)) return false;
      if (timeMode === 'b60_480' && !(t.minutes >= 60 && t.minutes <= 480)) return false;
      if (timeMode === 'gt480' && !(t.minutes > 480)) return false;
      return true;
    });
    rows.sort(function (a, b) {
      var ta = objectTotals(a), tb = objectTotals(b);
      if (sort === 'sumDesc') return tb.sum - ta.sum;
      if (sort === 'sumAsc') return ta.sum - tb.sum;
      if (sort === 'minutesDesc') return tb.minutes - ta.minutes;
      if (sort === 'minutesAsc') return ta.minutes - tb.minutes;
      var da = objectLastDate(a), db = objectLastDate(b);
      if (da !== db) return da < db ? 1 : -1;
      return tb.minutes - ta.minutes;
    });
    return rows;
  }

  var api = { toMin: toMin, dayMinutes: dayMinutes, workMinutes: workMinutes, workDaysCount: workDaysCount,
    workRates: workRates, objectTotals: objectTotals, closeDate: closeDate, periodSummary: periodSummary,
    averageRate: averageRate, rating: rating, fmtHM: fmtHM, fmtMoney: fmtMoney,
    composeAddress: composeAddress, displayAddress: displayAddress, workTitle: workTitle,
    deleteObject: deleteObject, deleteWork: deleteWork, deleteDay: deleteDay, catalogStats: catalogStats,
    objectDates: objectDates, objectLastDate: objectLastDate, objectMinutesOnDate: objectMinutesOnDate,
    groupObjectsByDate: groupObjectsByDate, calendarGroups: calendarGroups, addDays: addDays,
    periodWorkedDays: periodWorkedDays, objectSearchText: objectSearchText,
    matchesQuery: matchesQuery, filterObjects: filterObjects };
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  root.JournalLogic = api;
})(typeof window !== 'undefined' ? window : globalThis);
