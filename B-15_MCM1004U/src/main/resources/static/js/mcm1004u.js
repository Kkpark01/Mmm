/*
 * MCM1004U 取引先見積内容 グリッド操作（単価グリッド・点検情報グリッド。タブごとに1組）
 *
 * 【種別】新MCM共通仕様 5.2章 種別B（セル編集グリッド）。MCM0014U・MCM0019U の方式に合わせる。
 * 【内容】表示・グリッド操作のみ（入力チェック・金額計算・登録等の業務処理、サーバー通信は含まない）。
 *   - 列幅の手動調整（5.8章、最小5px、画面幅に合わせた自動拡大はしない：data-no-fill）
 *   - 横スクロール時の列固定（5.7章、data-frozen-cols：VB版の Frozen 列）
 *   - 列見出しクリックによる並び替え（9.1章）と、自画面の再表示後の並び替えの引き継ぎ
 *   - 明細行の高さの手動調整（5.8.2章、▶列の下端、最小3px）
 *   - 行選択（▶列）とセル選択の排他、セル選択／2クリック目・F2・文字入力での編集開始、キー操作（5.2章）
 *   - 選択中のテキストセルの待機状態（5.2.2章：IMEを1文字目から効かせる）
 *
 * 登録・タブ追加・期間調整・照会で送る値は、各入力欄の name（tabs[t].tankaRows[r].xxx）と照会ボタンの value
 * （サーバー上の行インデックス）が持っているため、並び替えで行の表示順が変わっても正しい行の値が送られる。
 *
 * ※ cscript による構文チェックのため ES5 の書き方にしている。
 */
(function () {
    'use strict';

    var grids = toArray(document.querySelectorAll('.mcm1004u-screen table.tanka-table, .mcm1004u-screen table.tenken-table'));
    if (!grids.length) return;

    var jaCollator = (window.Intl && typeof window.Intl.Collator === 'function') ? new window.Intl.Collator('ja') : null;
    var tplCache = {};

    function toArray(list) { return Array.prototype.slice.call(list || []); }
    function closest(el, selector) {
        return (el && typeof el.closest === 'function') ? el.closest(selector) : null;
    }
    function focusEl(el) {
        if (!el) return;
        try { el.focus({ preventScroll: true }); } catch (ev) { try { el.focus(); } catch (ev2) { /* 無視 */ } }
    }
    function fire(el, type) {
        try { el.dispatchEvent(new Event(type, { bubbles: true })); } catch (ev) { /* 古いブラウザは無視 */ }
    }
    function isDialogOpen() { return !!document.querySelector('dialog[open]'); }

    function populateSelect(sel) {
        if (!sel || sel.tagName !== 'SELECT') return;
        var tplId = sel.getAttribute('data-lazy-options');
        if (!tplId || sel.getAttribute('data-lazy-loaded') === '1') return;
        var tpl = tplCache[tplId] || (tplCache[tplId] = document.getElementById(tplId));
        if (!tpl || !tpl.content) return;
        var curVal = sel.value;
        var curText = (sel.selectedIndex >= 0 && sel.options[sel.selectedIndex]) ? sel.options[sel.selectedIndex].text : '';
        var frag = tpl.content.cloneNode(true);
        var opts = frag.querySelectorAll('option');
        var matched = false;
        for (var i = 0; i < opts.length; i++) {
            if (opts[i].value === curVal) {
                matched = true;
                break;
            }
        }
        if (curVal !== '' && !matched) {
            var extra = document.createElement('option');
            extra.value = curVal;
            extra.textContent = curText || curVal;
            if (opts.length > 0 && opts[0].nextSibling) frag.insertBefore(extra, opts[0].nextSibling);
            else frag.appendChild(extra);
        }
        sel.innerHTML = '';
        sel.appendChild(frag);
        sel.value = curVal;
        sel.setAttribute('data-lazy-loaded', '1');
    }

    /* 【VB版準拠】▶（現在行マーカー＝CurrentRow）は row-active、行選択（グレー＝SelectedRows）は selected で表す。
     *   ▶はグリッドごとに1つ（範囲は tr の属するテーブルに限定し、別グリッドの▶は消さない）。表示だけに使う。 */
    function setActiveRow(tr) {
        var table = closest(tr, 'table');
        if (!table) return;
        var prev = table.__activeRow;
        if (prev && prev !== tr) {
            prev.classList.remove('row-active');
            var prevPtr = prev.querySelector('td.row-pointer');
            if (prevPtr) prevPtr.tabIndex = -1;
        }
        tr.classList.add('row-active');
        var curPtr = tr.querySelector('td.row-pointer');
        if (curPtr) curPtr.tabIndex = 0;
        table.__activeRow = tr;
    }
    /* 【共通仕様7章】Tab停止はグリッドごとに現在行（▶の行）の▶列セルの1つだけにする（roving tabindex）。
     *   行内の入力欄・ボタン・プルダウンは HTML 側で tabindex=-1 を設定済み。 */
    function updateTabStops(table) {
        var active = table.__activeRow;
        if (!active || active.parentElement !== table.tBodies[0] || !active.classList.contains('row-active')) {
            var rows = dataRows(table);
            active = rows.filter(function (r) { return r.classList.contains('row-active'); })[0] ||
                     rows.filter(function (r) { return !r.hidden && r.style.display !== 'none'; })[0];
            if (active) table.__activeRow = active;
        }
        if (active) {
            var p = active.querySelector('td.row-pointer');
            if (p) p.tabIndex = 0;
        }
    }
    /* 【VB版準拠】▶が無いグリッドは表示中の先頭データ行に▶だけを付ける（行選択は付けない。行が無ければ何もしない） */
    function ensureFirstRowMarker(table) {
        if (table.__activeRow && table.__activeRow.classList.contains('row-active')) return;
        var rows = dataRows(table);
        for (var i = 0; i < rows.length; i++) {
            if (!rows[i].hidden && rows[i].style.display !== 'none') {
                setActiveRow(rows[i]);
                return;
            }
        }
    }
    function dataRows(table) {
        var tbody = table.tBodies[0];
        if (!tbody) return [];
        var rows = tbody.rows;
        var out = [];
        for (var i = 0; i < rows.length; i++) {
            if (rows[i].cells.length && rows[i].cells[0].classList.contains('row-pointer')) {
                out.push(rows[i]);
            }
        }
        return out;
    }
    function gridKind(table) { return table.classList.contains('tanka-table') ? 'tanka' : 'tenken'; }
    function tabIndexOf(table) {
        var panes = toArray(document.querySelectorAll('.mcm1004u-screen .tab-pane'));
        return panes.indexOf(closest(table, '.tab-pane'));
    }

    /* ============ 列幅リサイズ＋横スクロール時の列固定（共通仕様5.7章・5.8章／MCM0019U・MCM1010U準拠） ============ */
    function setupColumnResize(table) {
        var cols = toArray(table.querySelectorAll('colgroup col'));
        if (!cols.length) return;
        var container = table.parentElement; // .table-responsive（スクロール枠）
        /* 初期幅は colgroup の値のまま（data-no-fill：画面幅が余っても最終列を広げない） */
        var widths = cols.map(function (c) {
            var w = parseFloat(c.style.width);
            return Math.round(isNaN(w) ? c.getBoundingClientRect().width : w);
        });
        /*
         * data-frozen-cols：先頭から指定列数を横スクロール時に固定する。
         * 列幅は変更できるため、各固定列の left 値（先行する固定列幅の累積）を列幅の変更に合わせて計算し直す。
         * 列は td／th だけを数える :nth-of-type で指定する（固定列の position:sticky は CSS の .frozen）。
         */
        var frozen = parseInt(table.getAttribute('data-frozen-cols'), 10) || 0;
        var frozenStyle = null;
        function updateFrozen() {
            var left = 0;
            if (frozen && table.id) {
                if (!frozenStyle) { frozenStyle = document.createElement('style'); document.head.appendChild(frozenStyle); }
                var css = '';
                for (var i = 0; i < frozen && i < cols.length; i++) {
                    css += '#' + table.id + ' tr > th:nth-of-type(' + (i + 1) + '), #' + table.id +
                           ' tr > td:nth-of-type(' + (i + 1) + ') { left: ' + left + 'px; }\n';
                    left += widths[i] || 0;
                }
                frozenStyle.textContent = css;
            }
            /* キー移動時のスクロールで、移動先セルが固定列・固定見出しの下に隠れないようにする */
            if (container) {
                container.style.scrollPaddingLeft = left + 'px';
                if (table.tHead && table.tHead.offsetHeight) container.style.scrollPaddingTop = table.tHead.offsetHeight + 'px';
            }
        }
        table.__updateFrozen = updateFrozen;
        function applyWidths() {
            var total = 0;
            widths.forEach(function (w, i) { cols[i].style.width = w + 'px'; total += w; });
            /* table にも合計幅を明示し、ドラッグした列以外の幅が変わらないようにする（5.8.1章） */
            table.style.width = total + 'px';
            updateFrozen();
        }
        toArray(table.querySelectorAll('thead th')).forEach(function (th, idx) {
            if (idx >= cols.length) return;
            var handle = document.createElement('span');
            handle.className = 'col-resizer';
            th.appendChild(handle);
            var startX = 0, startW = 0;
            function onMove(ev) {
                var x = ev.touches ? ev.touches[0].clientX : ev.clientX;
                /* 列の最小幅は5px（VB版 DataGridView の既定 MinimumWidth） */
                widths[idx] = Math.max(5, Math.round(startW + (x - startX)));
                applyWidths();
            }
            function onUp() {
                document.removeEventListener('mousemove', onMove);
                document.removeEventListener('mouseup', onUp);
                document.removeEventListener('touchmove', onMove);
                document.removeEventListener('touchend', onUp);
                document.body.classList.remove('col-resizing');
            }
            function onDown(ev) {
                ev.preventDefault();
                ev.stopPropagation();
                startX = ev.touches ? ev.touches[0].clientX : ev.clientX;
                startW = widths[idx];
                document.body.classList.add('col-resizing');
                document.addEventListener('mousemove', onMove);
                document.addEventListener('mouseup', onUp);
                document.addEventListener('touchmove', onMove, { passive: false });
                document.addEventListener('touchend', onUp);
            }
            handle.addEventListener('mousedown', onDown);
            handle.addEventListener('touchstart', onDown, { passive: false });
        });
        applyWidths();
    }

    /* ============ 列見出しクリックによる並び替え（共通仕様9.1章／MCM0014U・MCM1009U準拠） ============ */
    function setupHeaderSort(table) {
        var tbody = table.tBodies[0];
        var headers = toArray(table.querySelectorAll('thead th.sortable'));
        var state = { th: null, dir: null };
        table.__sortState = state;
        if (!tbody || !headers.length) return;
        var downOnGrip = false;

        function cellValue(tr, idx, type) {
            var td = tr.cells[idx];
            if (type === 'checkbox') {
                var cb = td ? td.querySelector('input[type=checkbox]') : null;
                return (cb && cb.checked) ? 1 : 0;
            }
            var text = '';
            if (td) {
                var sel = td.querySelector('select');
                var inp = td.querySelector('input:not([type=hidden]):not([type=checkbox])');
                if (sel) text = sel.selectedIndex >= 0 ? sel.options[sel.selectedIndex].text : '';
                else if (inp) text = inp.value;
                else text = td.textContent;
            }
            text = String(text == null ? '' : text).trim();
            if (type === 'number') {
                var s = text.replace(/[\u00a5\uffe5,\s]/g, '');
                var n = parseFloat(s);
                return (s === '' || isNaN(n)) ? Number.NEGATIVE_INFINITY : n;
            }
            return text;
        }
        function compareValues(a, b, type) {
            if (type === 'number' || type === 'checkbox' || type === 'date') return a < b ? -1 : (a > b ? 1 : 0);
            return jaCollator ? jaCollator.compare(a, b) : a.localeCompare(b, 'ja');
        }
        function updateIndicators() {
            headers.forEach(function (th) {
                var ind = th.querySelector('.sort-indicator');
                if (ind) ind.textContent = (th === state.th) ? (state.dir === 'asc' ? '\u25b2' : '\u25bc') : '';
                th.classList.toggle('sorted', th === state.th);
            });
        }
        /* ▶列の行番号（送信しない表示用）を表示順で振り直す */
        function renumberRows() {
            dataRows(table).forEach(function (tr, i) {
                var num = tr.querySelector('.row-number');
                if (num) num.textContent = String(i + 1);
                var p = tr.querySelector('td.row-pointer');
                if (p) p.setAttribute('aria-label', (i + 1) + '\u884c\u76ee\u3092\u9078\u629e');
            });
        }
        function sortBy(th, dir) {
            var type = th.getAttribute('data-sort-type') || 'text';
            var idx = th.cellIndex;
            var factor = dir === 'asc' ? 1 : -1;
            state.th = th;
            state.dir = dir;
            var keyed = dataRows(table).map(function (tr, i) { return { tr: tr, v: cellValue(tr, idx, type), i: i }; });
            keyed.sort(function (a, b) {
                var c = compareValues(a.v, b.v, type);
                return c !== 0 ? c * factor : a.i - b.i;
            });
            var frag = document.createDocumentFragment();
            keyed.forEach(function (k) { frag.appendChild(k.tr); });
            toArray(tbody.rows).forEach(function (tr) { if (!tr.cells.length || !tr.cells[0].classList.contains('row-pointer')) frag.appendChild(tr); });
            tbody.appendChild(frag);
            renumberRows();
            updateIndicators();
        }
        table.__sortByKey = function (key, dir) {
            var th = headers.filter(function (h) { return h.getAttribute('data-sort-key') === key; })[0];
            if (th && (dir === 'asc' || dir === 'desc')) sortBy(th, dir);
        };
        headers.forEach(function (th) {
            th.addEventListener('mousedown', function (e) { downOnGrip = !!closest(e.target, '.col-resizer'); }, true);
            th.addEventListener('click', function (e) {
                if (downOnGrip || closest(e.target, '.col-resizer')) { downOnGrip = false; return; }
                sortBy(th, (state.th === th && state.dir === 'asc') ? 'desc' : 'asc');
            });
        });
    }

    /* ============ 自画面の再表示で並び替えの状態を引き継ぐ（共通仕様9.1章） ============ */
    var SORT_STORAGE_KEY = 'mcm1004uSort';
    function saveSortBeforeReload() {
        var saved = {}, any = false;
        grids.forEach(function (table) {
            var st = table.__sortState;
            if (!st || !st.th) return;
            var t = String(tabIndexOf(table));
            if (!saved[t]) saved[t] = {};
            saved[t][gridKind(table)] = { key: st.th.getAttribute('data-sort-key'), dir: st.dir };
            any = true;
        });
        try {
            if (any) sessionStorage.setItem(SORT_STORAGE_KEY, JSON.stringify(saved));
            else sessionStorage.removeItem(SORT_STORAGE_KEY);
        } catch (ev) { /* sessionStorage が使えない環境では引き継がない */ }
    }
    function restoreSortAfterReload() {
        var raw = null, saved = null;
        try {
            raw = sessionStorage.getItem(SORT_STORAGE_KEY);
            sessionStorage.removeItem(SORT_STORAGE_KEY);
        } catch (ev) { raw = null; }
        if (!raw) return;
        try { saved = JSON.parse(raw); } catch (ev2) { saved = null; }
        if (!saved) return;
        grids.forEach(function (table) {
            var t = saved[String(tabIndexOf(table))];
            var s = t ? t[gridKind(table)] : null;
            if (s && typeof table.__sortByKey === 'function') table.__sortByKey(s.key, s.dir);
        });
    }
    document.addEventListener('submit', function (e) {
        if (e.defaultPrevented) return;
        var form = e.target;
        if (!form || (form.id !== 'estimateForm' && form.id !== 'lockReleaseForm')) return;
        var submitter = e.submitter;
        if (submitter && submitter.getAttribute('formtarget')) return;
        saveSortBeforeReload();
    }, false);

    /* ============ 明細行の高さのユーザー手動調整（共通仕様5.8.2章／MCM0019U準拠） ============
     * .row-resizer は HTML 側に静的配置し、ここではドラッグ操作のみ委譲処理する（MutationObserver 不使用）。
     */
    (function setupRowResizeDrag() {
        var MIN_HEIGHT = 3;
        var suppressClick = false;
        window.addEventListener('click', function (e) {
            if (!suppressClick) return;
            suppressClick = false;
            e.preventDefault();
            e.stopPropagation();
        }, true);
        window.addEventListener('mousedown', function (e) {
            var grip = closest(e.target, '.mcm1004u-screen .mcm-grid tbody td.row-pointer .row-resizer');
            if (!grip || e.button !== 0) return;
            var tr = closest(grip, 'tr');
            if (!tr) return;
            e.preventDefault();
            e.stopPropagation();
            var startY = e.clientY;
            var startH = tr.getBoundingClientRect().height;
            document.body.classList.add('row-resizing');
            suppressClick = true;
            function onMove(ev) {
                var h = Math.max(MIN_HEIGHT, Math.round(startH + (ev.clientY - startY)));
                tr.classList.add('row-resized');
                tr.style.setProperty('--row-h', h + 'px');
            }
            function onUp() {
                document.body.classList.remove('row-resizing');
                document.removeEventListener('mousemove', onMove);
                document.removeEventListener('mouseup', onUp);
                setTimeout(function () { suppressClick = false; }, 0);
            }
            document.addEventListener('mousemove', onMove);
            document.addEventListener('mouseup', onUp);
        }, true);
    })();

    /* ============ 行選択・セル選択・セル編集・キー操作（共通仕様5.2章 種別B／MCM0014U・MCM0019U準拠） ============ */
    function setupGridEdit(table) {
        var tbody = table.tBodies[0];
        if (!tbody) return;
        var formEl = closest(table, 'form');
        var tableNoAuth = !!(formEl && formEl.getAttribute('data-view-flg') === 'false');
        var selTd = null, selectedRow = null, editing = null, armed = null, armStarting = false, pointerOnControl = false;

        function canEdit(inp) { return !!(inp && !inp.disabled && !tableNoAuth && !inp.classList.contains('grid-noauth')); }
        function cellInput(td) { return td ? td.querySelector('.grid-input') : null; }
        function cellCheck(td) { return td ? td.querySelector('.grid-check') : null; }
        function isRow(tr) { return !!(tr && tr.parentElement === tbody && tr.cells.length && tr.cells[0].classList.contains('row-pointer')); }
        function isVisibleRow(tr) { return isRow(tr) && !tr.hidden && tr.style.display !== 'none'; }
        function isNavTd(td) {
            return !!(td && td.tagName === 'TD' && !td.classList.contains('row-pointer') && isRow(td.parentElement));
        }
        function gridTd(el) {
            var td = closest(el, 'td');
            return (td && isRow(td.parentElement)) ? td : null;
        }

        /* ----- 行選択（▶列・O(1)解除） ----- */
        function clearRowSel() {
            if (!selectedRow) return;
            selectedRow.classList.remove('selected');
            selectedRow.removeAttribute('aria-selected');
            var p = selectedRow.querySelector('td.row-pointer');
            if (p) p.setAttribute('aria-pressed', 'false');
            selectedRow = null;
        }
        function selectRow(tr) {
            stopEdit(); clearSel(); clearRowSel();
            if (!tr) return;
            tr.classList.add('selected');
            selectedRow = tr;
            setActiveRow(tr);
            tr.setAttribute('aria-selected', 'true');
            var p = tr.querySelector('td.row-pointer');
            if (p) p.setAttribute('aria-pressed', 'true');
        }

        /* ----- 待機状態・編集（O(1)） ----- */
        function arm(td) {
            disarm();
            var inp = td ? td.querySelector('input.grid-input') : null;
            if (!inp || inp.type !== 'text' || !canEdit(inp)) return null;
            inp.setAttribute('data-mcm-armed', '1');
            inp.removeAttribute('readonly');
            armed = inp;
            return inp;
        }
        function disarm() {
            if (armed && armed !== editing && !armStarting) {
                armed.removeAttribute('data-mcm-armed');
                armed.setAttribute('readonly', 'readonly');
            }
            armed = null;
        }
        function clearSel() {
            if (selTd) {
                selTd.classList.remove('cell-selected');
                selTd = null;
            }
            disarm();
        }
        function stopEdit() {
            if (editing) {
                var ed = editing;
                editing = null;
                try { ed.blur(); } catch (ev) { /* 無視 */ }
                ed.removeAttribute('data-mcm-armed');
                if (ed.tagName === 'INPUT') ed.setAttribute('readonly', 'readonly');
            }
            if (armed) {
                armed.removeAttribute('data-mcm-armed');
                armed.setAttribute('readonly', 'readonly');
                armed = null;
            }
            try { var s = window.getSelection(); if (s) s.removeAllRanges(); } catch (ev2) { /* 無視 */ }
        }
        function focusTarget(td) {
            var f = cellInput(td);
            if (f && f.tagName === 'INPUT' && !f.disabled) return f;
            if (!td.hasAttribute('tabindex')) td.tabIndex = -1;
            return td;
        }
        function selectTd(td) {
            if (!td) return;
            clearRowSel();
            setActiveRow(td.parentElement);
            stopEdit(); clearSel();
            selTd = td; td.classList.add('cell-selected');
            arm(td);
            focusEl(focusTarget(td));
        }
        function startEdit(td, typedChar, caretEnd, fromArmed) {
            if (!td) return;
            var inp = cellInput(td);
            if (!canEdit(inp)) return;
            inp.__editOrigValue = inp.value;
            clearRowSel();
            setActiveRow(td.parentElement);
            clearSel();
            if (inp.tagName === 'SELECT') {
                populateSelect(inp);
                editing = inp;
                focusEl(inp);
                return;
            }
            inp.removeAttribute('data-mcm-armed');
            inp.removeAttribute('readonly');
            editing = inp;
            armed = null;
            if (typedChar != null) {
                inp.value = typedChar;
                if (!fromArmed) fire(inp, 'input');
            } else if (inp.classList.contains('yen-input')) {
                if (typeof window.__mcm1004uStripYen === 'function') window.__mcm1004uStripYen(inp);
            }
            if (fromArmed) return;
            setTimeout(function () {
                focusEl(inp);
                if (typedChar != null || caretEnd) {
                    var L = inp.value.length;
                    try { inp.setSelectionRange(L, L); } catch (ev) { /* type=number は対象外 */ }
                } else {
                    try { inp.select(); } catch (ev2) { /* 無視 */ }
                }
            }, 0);
        }
        function beginOverwriteFromArmed() {
            if (!armed || !selTd || editing) return false;
            var td = selTd, inp = armed;
            armStarting = true;
            try { startEdit(td, '', false, true); } finally { armStarting = false; }
            if (editing === inp) return true;
            inp.removeAttribute('data-mcm-armed');
            inp.setAttribute('readonly', 'readonly');
            return false;
        }
        function commitToSelected(td) {
            stopEdit();
            selTd = td; td.classList.add('cell-selected');
            arm(td);
            focusEl(focusTarget(td));
        }
        function moveTo(target) {
            if (!target) return;
            selectTd(target);
            if (table.__updateFrozen) table.__updateFrozen();
            try { target.scrollIntoView({ block: 'nearest', inline: 'nearest' }); } catch (ev) { /* 無視 */ }
        }
        table.__selectInitialCell = function () {
            var rows = dataRows(table);
            var row = null;
            for (var i = 0; i < rows.length; i++) {
                if (isVisibleRow(rows[i])) { row = rows[i]; break; }
            }
            var td = row && row.cells[1];
            if (!td || !isNavTd(td)) { clearSel(); return; }
            clearRowSel();
            setActiveRow(row);
            stopEdit(); clearSel();
            selTd = td; td.classList.add('cell-selected');
        };
        function toggleCheck(chk) {
            if (!canEdit(chk)) return;
            chk.checked = !chk.checked;
            fire(chk, 'input');
            fire(chk, 'change');
        }

        function findVertical(td, dir) {
            var ci = td.cellIndex;
            var r = dir > 0 ? td.parentElement.nextElementSibling : td.parentElement.previousElementSibling;
            while (r) {
                if (isVisibleRow(r) && isNavTd(r.cells[ci])) return r.cells[ci];
                r = dir > 0 ? r.nextElementSibling : r.previousElementSibling;
            }
            return null;
        }
        function findHorizontal(td, dir) {
            var cells = td.parentElement.cells;
            for (var j = td.cellIndex + dir; j >= 0 && j < cells.length; j += dir) { if (isNavTd(cells[j])) return cells[j]; }
            return null;
        }
        function findTab(td, dir) {
            var h = findHorizontal(td, dir);
            if (h) return h;
            var r = dir > 0 ? td.parentElement.nextElementSibling : td.parentElement.previousElementSibling;
            while (r) {
                if (isVisibleRow(r)) {
                    var cells = toArray(r.cells);
                    if (dir < 0) cells.reverse();
                    var c = cells.filter(isNavTd)[0];
                    if (c) return c;
                }
                r = dir > 0 ? r.nextElementSibling : r.previousElementSibling;
            }
            return null;
        }
        function findPointerVertical(pointer, dir) {
            var r = dir > 0 ? pointer.parentElement.nextElementSibling : pointer.parentElement.previousElementSibling;
            while (r) {
                if (isVisibleRow(r)) return r.querySelector('td.row-pointer');
                r = dir > 0 ? r.nextElementSibling : r.previousElementSibling;
            }
            return null;
        }

        /* 待機中の金額欄は、選択中の表示（「¥」「,」付き）のままにする */
        tbody.addEventListener('focus', function (e) {
            var t = e.target;
            if (t && t === armed && t !== editing && t.classList && t.classList.contains('yen-input')) e.stopPropagation();
        }, true);

        /* === ▶列：行選択。セル選択・編集は解除する（行選択とセル選択の排他） === */
        tbody.addEventListener('mousedown', function (e) {
            var p = closest(e.target, 'td.row-pointer');
            if (!p || !tbody.contains(p) || closest(e.target, '.row-resizer')) return;
            stopEdit(); clearSel();
        }, true);
        tbody.addEventListener('click', function (e) {
            var p = closest(e.target, 'td.row-pointer');
            if (!p || !tbody.contains(p) || closest(e.target, '.row-resizer')) return;
            selectRow(p.parentElement);
            focusEl(p);
        });
        /* === データセル：1クリック目＝セル選択、2クリック目＝編集開始 === */
        tbody.addEventListener('mousedown', function (e) {
            if (e.button !== 0) return;
            var td = gridTd(e.target);
            if (!td || !isNavTd(td) || closest(e.target, '.row-resizer')) return;
            if (closest(e.target, 'button, a')) {
                pointerOnControl = true;
                setTimeout(function () { pointerOnControl = false; }, 0);
                return;
            }
            var chk = cellCheck(td);
            if (chk) {
                if (e.target !== chk) e.preventDefault();
                selectTd(td);
                return;
            }
            var inp = cellInput(td);
            if (!inp) { e.preventDefault(); selectTd(td); return; }
            if (inp === editing) {
                if (inp.tagName === 'SELECT') populateSelect(inp);
                return;
            }
            if (td === selTd && canEdit(inp)) {
                if (inp.tagName === 'SELECT') populateSelect(inp);
                else e.preventDefault();
                startEdit(td);
                return;
            }
            e.preventDefault();
            selectTd(td);
        });
        tbody.addEventListener('focusin', function (e) {
            if (e.target && e.target.tagName === 'SELECT') populateSelect(e.target);
            if (pointerOnControl) return;
            var td = gridTd(e.target);
            if (!td || td.classList.contains('row-pointer') || td === selTd || (editing && closest(editing, 'td') === td)) return;
            if (isNavTd(td)) selectTd(td);
        });
        tbody.addEventListener('beforeinput', function (e) {
            if (!armed || e.target !== armed || editing) return;
            var t = e.inputType || '';
            if (t === 'insertText' || t === 'insertCompositionText' || t === 'insertFromPaste' || t === 'insertFromDrop') {
                if (!beginOverwriteFromArmed() && e.cancelable) e.preventDefault();
                return;
            }
            if (e.cancelable) e.preventDefault();
        }, true);
        tbody.addEventListener('keyup', function (e) {
            if ((e.key === ' ' || e.key === 'Spacebar') && (cellCheck(gridTd(e.target)) || (selTd && cellCheck(selTd)))) e.preventDefault();
        });

        tbody.addEventListener('keydown', function (e) {
            if (isDialogOpen()) return;
            if (armed && !editing && document.activeElement === armed) {
                if (e.isComposing || e.keyCode === 229) { beginOverwriteFromArmed(); return; }
                if ((e.ctrlKey || e.metaKey) && !e.altKey) {
                    var ck = String(e.key || '').toLowerCase();
                    if (ck === 'v') { if (!beginOverwriteFromArmed()) e.preventDefault(); return; }
                    if (ck === 'x' || ck === 'z' || ck === 'y') { e.preventDefault(); return; }
                    return;
                }
                if (!e.altKey && typeof e.key === 'string' && e.key.length === 1) {
                    if (!beginOverwriteFromArmed()) e.preventDefault();
                    return;
                }
            }
            if (e.isComposing || e.keyCode === 229) return;
            if (e.ctrlKey || e.altKey || e.metaKey) return;
            var key = e.key;
            var act = document.activeElement;

            var pointer = closest(act, 'td.row-pointer');
            if (pointer && tbody.contains(pointer)) {
                var ptr = pointer.parentElement;
                if (key === ' ' || key === 'Spacebar' || (key === 'Enter' && !ptr.classList.contains('selected'))) {
                    e.preventDefault();
                    if (!e.repeat) selectRow(ptr);
                    return;
                }
                if (key === 'ArrowUp' || key === 'ArrowDown' || key === 'Enter') {
                    e.preventDefault();
                    var mt = findPointerVertical(pointer, key === 'ArrowUp' ? -1 : 1);
                    if (mt) {
                        selectRow(mt.parentElement);
                        focusEl(mt);
                        try { mt.parentElement.scrollIntoView({ block: 'nearest' }); } catch (ev) { /* 無視 */ }
                    }
                    return;
                }
                if (key === 'ArrowRight' || (key === 'Tab' && !e.shiftKey)) {
                    e.preventDefault();
                    var first = findHorizontal(pointer, 1);
                    if (first) moveTo(first);
                    return;
                }
                if (key === 'ArrowLeft') { e.preventDefault(); return; }
                return;
            }

            if (editing) {
                var etd = closest(editing, 'td');
                if (key === 'Escape' || key === 'Esc') {
                    e.preventDefault();
                    if (editing.__editOrigValue !== undefined) {
                        editing.value = editing.__editOrigValue;
                        fire(editing, 'input');
                        if (editing.tagName === 'SELECT') fire(editing, 'change');
                    }
                    commitToSelected(etd);
                    return;
                }
                if (editing.tagName === 'SELECT' && key === ' ') { e.preventDefault(); return; }
                if (editing.tagName === 'SELECT' && (key === 'ArrowUp' || key === 'ArrowDown')) return;
                if (key === 'ArrowRight' || key === 'ArrowLeft') {
                    if (e.shiftKey) return;
                    var caretS = null, caretE = null;
                    try { caretS = editing.selectionStart; caretE = editing.selectionEnd; } catch (ev) { }
                    if (typeof caretS === 'number' && typeof caretE === 'number') {
                        if (caretS !== caretE) return;
                        if (key === 'ArrowRight' && caretE < String(editing.value || '').length) return;
                        if (key === 'ArrowLeft' && caretS > 0) return;
                    }
                }
                var et = null;
                if (key === 'Enter' || key === 'ArrowDown') et = findVertical(etd, 1);
                else if (key === 'ArrowUp') et = findVertical(etd, -1);
                else if (key === 'ArrowRight') et = findHorizontal(etd, 1);
                else if (key === 'ArrowLeft') et = findHorizontal(etd, -1);
                else if (key === 'Tab') et = findTab(etd, e.shiftKey ? -1 : 1);
                else return;
                if (!et) {
                    if (key === 'Tab') { stopEdit(); clearSel(); return; }
                    e.preventDefault();
                    commitToSelected(etd);
                    return;
                }
                e.preventDefault();
                commitToSelected(etd);
                moveTo(et);
                return;
            }

            if (!selTd || !tbody.contains(selTd)) return;
            var target = null;
            if (key === 'ArrowDown' || key === 'Enter') target = findVertical(selTd, 1);
            else if (key === 'ArrowUp') target = findVertical(selTd, -1);
            else if (key === 'ArrowRight') target = findHorizontal(selTd, 1);
            else if (key === 'ArrowLeft') target = findHorizontal(selTd, -1);
            else if (key === 'Tab') {
                target = findTab(selTd, e.shiftKey ? -1 : 1);
                if (!target) { clearSel(); return; }
            }
            if (target) { e.preventDefault(); moveTo(target); return; }
            if (key === 'Enter' || key.indexOf('Arrow') === 0) { e.preventDefault(); return; }
            var chk = cellCheck(selTd);
            if (chk) {
                if (key === ' ' || key === 'Spacebar') { e.preventDefault(); if (!e.repeat) toggleCheck(chk); }
                return;
            }
            var btn = selTd.querySelector('button');
            if (btn) {
                if (key === ' ' || key === 'Spacebar') { e.preventDefault(); if (!e.repeat && !btn.disabled) btn.click(); }
                return;
            }
            var inp = cellInput(selTd);
            if (!inp) return;
            if (!canEdit(inp)) { if (key === 'F2' || key === 'Backspace' || key === 'Delete' || key.length === 1) e.preventDefault(); return; }
            if (key === 'F2') { e.preventDefault(); startEdit(selTd, null, true); return; }
            if (key === 'Backspace' || key === 'Delete') { e.preventDefault(); startEdit(selTd, ''); return; }
            if (key.length === 1) {
                e.preventDefault();
                if (inp.tagName === 'SELECT') { if (!(key === ' ' && (e.repeat || inp.disabled))) startEdit(selTd); }
                else startEdit(selTd, key);
            }
        });

        document.addEventListener('mousedown', function (e) {
            if (tbody.contains(e.target) || closest(e.target, 'dialog')) return;
            if (!editing && !selTd) return;
            if (table.tHead && table.tHead.contains(e.target)) {
                if (editing) commitToSelected(closest(editing, 'td'));
                return;
            }
            stopEdit(); disarm();
        });
    }

    /* 【共通仕様7.1章】数値入力欄はマウスホイールで値を増減させない */
    document.addEventListener('wheel', function (e) {
        var t = e.target;
        if (t && t.tagName === 'INPUT' && t.type === 'number' && e.cancelable) e.preventDefault();
    }, { passive: false });

    grids.forEach(function (table) {
        setupColumnResize(table);
        setupHeaderSort(table);
        setupGridEdit(table);
    });
    restoreSortAfterReload();
    grids.forEach(ensureFirstRowMarker);
    grids.forEach(function (table) {
        updateTabStops(table);
        if (table.__selectInitialCell) table.__selectInitialCell();
    });

    /* タブ切替で表示されたグリッドの固定列・見出し分のスクロール余白を計算し直す（非表示中は見出しの高さが0のため） */
    toArray(document.querySelectorAll('.mcm1004u-screen .nav-link')).forEach(function (tab) {
        tab.addEventListener('click', function () {
            setTimeout(function () { grids.forEach(function (t) { if (t.__updateFrozen) t.__updateFrozen(); }); }, 0);
        });
    });
})();
