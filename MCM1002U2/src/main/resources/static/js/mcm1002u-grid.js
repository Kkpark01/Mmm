/*
 * MCM1002U（見積依頼機器選定 1/2・2/2）専用：グリッド操作
 *   共通仕様5章（セル選択・キー操作・列幅・行高・列固定）・9.1章（列見出しクリックの並び替え）
 *   MCM0016U・MCM0017U・MCM0019U の実装に準拠する。
 *
 *   Mcm1002uGrid.setup(tableId, options)
 *     options.editable    : true=セル選択・キー操作あり（種別B）／false=クリック選択のみ（種別A）
 *     options.onRowChange : 現在行（▶）が変わった時の処理（子グリッドの絞り込み等。クリック・キー移動の両方で呼ぶ）
 *   列固定は table の data-frozen-cols、並び替えは th.sortable（data-sort-key・data-sort-type）で指定する。
 *
 *   ※ 並び替えは行（tr）をDOM上で入れ替えるだけで、name のインデックス・hidden・行の data 属性は変更しない。
 *     サーバーへは並び替え前と同じ「インデックス＝元の行」の組で送信される。
 */
(function (window, document) {
    'use strict';
    if (window.Mcm1002uGrid) return;

    var SORT_STORAGE_KEY = 'mcm1002uSort';
    var grids = [];

    function slice(list) { return Array.prototype.slice.call(list || []); }
    function focusNoScroll(el) {
        if (!el) return;
        try { el.focus({ preventScroll: true }); } catch (e) { try { el.focus(); } catch (e2) { } }
    }
    /* 共通メッセージ（mcm-notifications.js）の確認・エラーダイアログを表示中か */
    function isDialogOpen() { return !!document.querySelector('dialog[open]'); }
    /* データ行（▶列のラジオを持つ行）。「データがありません」行は対象外 */
    function isDataRow(tr) { return !!(tr && tr.tagName === 'TR' && tr.querySelector('.row-select-radio')); }
    function isVisibleRow(tr) { return isDataRow(tr) && tr.style.display !== 'none'; }

    /* ▶列の行番号を、表示中の行だけを対象に1から振り直す */
    function renumber(table) {
        var no = 0;
        slice(table.tBodies[0].rows).forEach(function (tr) {
            var s = tr.querySelector('.row-no');
            if (!s || tr.style.display === 'none') return;
            no++;
            s.textContent = String(no);
        });
    }

    /* ========== 列幅リサイズ（最小5px）・横スクロール時の列固定 ========== */
    function setupColumns(g) {
        var table = g.table;
        var container = table.parentElement;
        var headRow = table.tHead && table.tHead.rows[0];
        if (!headRow) return;
        var ths = slice(headRow.cells);
        var widths = ths.map(function (th) {
            var w = parseFloat(th.style.width);
            return isNaN(w) ? Math.round(th.getBoundingClientRect().width) : Math.round(w);
        });
        var cg = table.querySelector('colgroup');
        if (!cg) {
            cg = document.createElement('colgroup');
            ths.forEach(function () { cg.appendChild(document.createElement('col')); });
            table.insertBefore(cg, table.firstChild);
        }
        var cols = slice(cg.querySelectorAll('col'));
        /* 列幅は colgroup で持つ（見出しの style 幅は初期値の読み取りにだけ使う） */
        ths.forEach(function (th) { th.style.width = ''; });

        /* data-frozen-cols：先頭から指定列数を横スクロール時に固定する（td／th だけを数える :nth-of-type） */
        var frozen = parseInt(table.getAttribute('data-frozen-cols'), 10) || 0;
        var frozenStyle = null;
        function updateFrozen() {
            if (!frozen) return;
            if (!frozenStyle) { frozenStyle = document.createElement('style'); document.head.appendChild(frozenStyle); }
            var id = '#' + table.id;
            var css = id + ' thead tr > th:nth-of-type(-n+' + frozen + ') { position: -webkit-sticky; position: sticky; z-index: 7; }\n'
                + id + ' tbody tr > td:nth-of-type(-n+' + frozen + ') { position: -webkit-sticky; position: sticky; z-index: 3; }\n';
            var left = 0;
            for (var i = 0; i < frozen && i < cols.length; i++) {
                css += id + ' tr > th:nth-of-type(' + (i + 1) + '), ' + id + ' tr > td:nth-of-type(' + (i + 1) + ') { left: ' + left + 'px; }\n';
                left += widths[i] || 0;
            }
            frozenStyle.textContent = css;
            /* キー移動時の scrollIntoView で、移動先セルが固定列の下に隠れないようにする */
            if (container) container.style.scrollPaddingLeft = left + 'px';
        }
        /* data-no-fill：画面幅が余っても最終列を広げず、初期幅のまま表示する */
        function applyWidths() {
            var total = 0;
            widths.forEach(function (w, i) { if (cols[i]) cols[i].style.width = w + 'px'; total += w; });
            table.style.width = total + 'px';
            updateFrozen();
        }
        applyWidths();
        /* 固定見出し（sticky）の高さ分、キー移動時の scrollIntoView で先頭行が見出しの下に隠れないようにする */
        if (container && table.tHead) {
            var headH = Math.round(table.tHead.getBoundingClientRect().height);
            if (headH > 0) container.style.scrollPaddingTop = headH + 'px';
        }

        ths.forEach(function (th, idx) {
            th.style.position = 'sticky';
            var handle = document.createElement('span');
            handle.className = 'col-resizer';
            th.appendChild(handle);
            var startX = 0, startW = 0;
            function onMove(ev) {
                var x = ev.touches ? ev.touches[0].clientX : ev.clientX;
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
                ev.preventDefault(); ev.stopPropagation();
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
    }

    /* ========== 列見出しクリックによる並び替え（共通仕様9.1章） ==========
     * data-sort-type：number=数値（カンマ・￥除去）、checkbox=チェックなし→あり、select=プルダウンの表示名、
     *                 date=日付（文字列比較）、未指定=文字列。空欄は昇順で先頭。値が同じ行は元の順序を保つ。
     * 「データがありません」行（データ行以外）は末尾に残す。並び替え後は▶列の行番号を振り直す。 */
    function setupSort(g) {
        var table = g.table;
        var tbody = table.tBodies[0];
        var headers = slice(table.querySelectorAll('thead th.sortable'));
        /* 【不具合修正 通番1132】並び替えリセット用に初期表示のデータ行順を保持する */
        var origDataRows = slice(tbody.rows).filter(isDataRow);
        g.sortState = { th: null, dir: null };
        g.headers = headers;
        if (!headers.length) return;
        var downOnGrip = false;

        function cellValue(tr, idx, type) {
            var td = tr.cells[idx];
            if (type === 'checkbox') {
                var cb = td ? td.querySelector('input[type="checkbox"]') : null;
                return (cb && cb.checked) ? 1 : 0;
            }
            var text = '';
            if (td) {
                var sel = td.querySelector('select');
                var inp = td.querySelector('input[type="text"]');
                if (sel) text = sel.selectedIndex >= 0 ? sel.options[sel.selectedIndex].text : '';
                else if (inp) text = inp.value;
                else text = td.textContent;
            }
            text = String(text == null ? '' : text).trim();
            if (type === 'number') {
                var s = text.replace(/[,，￥¥\\]/g, '');
                var n = parseFloat(s);
                return (s === '' || isNaN(n)) ? Number.NEGATIVE_INFINITY : n;
            }
            return text;
        }
        function compareValues(a, b, type) {
            if (type === 'number' || type === 'checkbox' || type === 'date') { return a < b ? -1 : (a > b ? 1 : 0); }
            return a.localeCompare(b, 'ja');
        }
        function updateIndicators() {
            headers.forEach(function (th) {
                var ind = th.querySelector('.sort-indicator');
                if (ind) ind.textContent = (th === g.sortState.th) ? (g.sortState.dir === 'asc' ? '▲' : '▼') : '';
                th.classList.toggle('sorted', th === g.sortState.th);
            });
        }
        g.sortBy = function (th, dir) {
            var type = th.getAttribute('data-sort-type') || 'text';
            var idx = th.cellIndex;
            g.sortState.th = th;
            g.sortState.dir = dir;
            var factor = dir === 'asc' ? 1 : -1;
            var rows = slice(tbody.rows);
            var data = rows.filter(isDataRow);
            var others = rows.filter(function (tr) { return !isDataRow(tr); });
            var keyed = data.map(function (tr, i) { return { tr: tr, v: cellValue(tr, idx, type), i: i }; });
            keyed.sort(function (a, b) {
                var c = compareValues(a.v, b.v, type);
                return c !== 0 ? c * factor : a.i - b.i;
            });
            var frag = document.createDocumentFragment();
            keyed.forEach(function (k) { frag.appendChild(k.tr); });
            others.forEach(function (tr) { frag.appendChild(tr); });
            tbody.appendChild(frag);
            renumber(table);
            updateIndicators();
        };
        /* 【不具合修正 通番1132】親グリッド切替時などに子グリッドの並び替え状態を初期状態へ戻す */
        g.resetSort = function () {
            if (!g.sortState.th) return;
            g.sortState.th = null;
            g.sortState.dir = null;
            var rows = slice(tbody.rows);
            var others = rows.filter(function (tr) { return !isDataRow(tr); });
            var frag = document.createDocumentFragment();
            origDataRows.forEach(function (tr) {
                if (tr.parentNode === tbody) frag.appendChild(tr);
            });
            others.forEach(function (tr) { frag.appendChild(tr); });
            tbody.appendChild(frag);
            renumber(table);
            updateIndicators();
        };

        headers.forEach(function (th) {
            /* 列幅調整のつまみから始まった操作では並び替えない（つまみの mousedown は伝播を止めるためキャプチャで判定） */
            th.addEventListener('mousedown', function (e) {
                downOnGrip = !!(e.target.closest && e.target.closest('.col-resizer'));
            }, true);
            th.addEventListener('click', function (e) {
                if (downOnGrip || (e.target.closest && e.target.closest('.col-resizer'))) { downOnGrip = false; return; }
                if (g.beforeSort) g.beforeSort();
                g.sortBy(th, (g.sortState.th === th && g.sortState.dir === 'asc') ? 'desc' : 'asc');
            });
        });
    }

    /* ========== 明細行の高さのユーザー手動調整（最小3px。▶列下端の掴みしろ） ========== */
    var MIN_ROW_HEIGHT = 3;
    var rowResizeReady = false;
    function ensureResizers(table) {
        table.querySelectorAll('tbody td.col-select').forEach(function (td) {
            if (td.querySelector('.row-resizer')) return;
            var grip = document.createElement('span');
            grip.className = 'row-resizer';
            grip.setAttribute('aria-hidden', 'true');
            td.appendChild(grip);
        });
    }
    function setupRowResize(g) {
        ensureResizers(g.table);
        new MutationObserver(function () { ensureResizers(g.table); }).observe(g.table.tBodies[0], { childList: true });
        if (rowResizeReady) return;
        rowResizeReady = true;
        /* 掴みしろの操作で▶列の行選択が起きないよう、直後の click を1回だけ止める */
        var suppressClick = false;
        window.addEventListener('click', function (e) {
            if (!suppressClick) return;
            suppressClick = false;
            e.preventDefault();
            e.stopPropagation();
        }, true);
        window.addEventListener('mousedown', function (e) {
            var grip = e.target.closest ? e.target.closest('.data-grid tbody td.col-select .row-resizer') : null;
            if (!grip || e.button !== 0) return;
            var tr = grip.closest('tr');
            if (!tr) return;
            e.preventDefault();
            e.stopPropagation();
            var startY = e.clientY;
            var startH = tr.getBoundingClientRect().height;
            document.body.classList.add('row-resizing');
            suppressClick = true;
            function onMove(ev) {
                var h = Math.max(MIN_ROW_HEIGHT, Math.round(startH + (ev.clientY - startY)));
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
    }

    /* ========== 行選択・セル選択・キー操作 ========== */
    function setupSelection(g) {
        var table = g.table;
        var tbody = table.tBodies[0];
        var editable = g.editable;
        var selTd = null;      // 選択中のセル
        var editing = null;    // 編集中の入力欄・プルダウン
        var armed = null;      // 選択中セルの待機状態の入力欄（readonly解除済み・未編集）
        var armStarting = false;

        var checkedRadio = tbody.querySelector('.row-select-radio:checked');
        g.currentRow = checkedRadio ? checkedRadio.closest('tr') : null;

        function textInput(td) { return td ? td.querySelector('input.grid-input[type="text"]') : null; }
        function selectEl(td) { return td ? td.querySelector('select') : null; }
        function checkEl(td) { return td ? td.querySelector('input[type="checkbox"]') : null; }
        function isNavTd(td) {
            return !!(td && td.tagName === 'TD' && !td.classList.contains('col-select')
                && tbody.contains(td) && isVisibleRow(td.parentElement));
        }
        function rowChanged(tr, force) {
            if (!tr) return;
            var changed = tr !== g.currentRow;
            g.currentRow = tr;
            if ((changed || force) && g.onRowChange) g.onRowChange(tr);
        }
        /* ▶マーカーは現在行に追従させる（ラジオの checked で▶を表示） */
        function checkRadio(tr) { var rb = tr.querySelector('.row-select-radio'); if (rb) rb.checked = true; }
        function clearRowSelected() {
            tbody.querySelectorAll('tr.row-selected').forEach(function (r) { r.classList.remove('row-selected'); });
        }
        function lockAll() {
            if (!editable) return;
            tbody.querySelectorAll('input.grid-input[type="text"]').forEach(function (i) { i.setAttribute('readonly', 'readonly'); });
        }
        function arm(td) {
            disarm();
            var inp = textInput(td);
            if (!inp || inp.disabled) return null;
            inp.removeAttribute('readonly');
            armed = inp;
            return inp;
        }
        function disarm() {
            /* 待機状態から編集を始める途中は readonly に戻さない（押したキーの IME 処理が取り消されるため） */
            if (armed && armed !== editing && !armStarting) armed.setAttribute('readonly', 'readonly');
            armed = null;
        }
        function clearSel() {
            tbody.querySelectorAll('td.cell-selected').forEach(function (td) { td.classList.remove('cell-selected'); });
            selTd = null;
            disarm();
        }
        function stopEdit() {
            if (editing) { var e = editing; editing = null; try { e.blur(); } catch (ex) { } }
            lockAll();
            try { var sel = window.getSelection(); if (sel) sel.removeAllRanges(); } catch (ex) { }
        }
        function focusCell(td) {
            var f = arm(td);
            if (!f) {
                var cb = checkEl(td);
                if (cb && !cb.disabled && !cb.classList.contains('jikantai-locked')) f = cb;
            }
            if (!f) {
                /* 入力欄の無いセル・プルダウンのセルは、セル自体にフォーカスを当ててキー操作の起点にする */
                if (!td.hasAttribute('tabindex')) td.tabIndex = -1;
                f = td;
            }
            focusNoScroll(f);
        }
        /* セル選択（行選択は解除する：行選択とセル選択は排他） */
        function selectTd(td) {
            if (!td) return;
            clearRowSelected();
            stopEdit();
            clearSel();
            selTd = td;
            td.classList.add('cell-selected');
            var tr = td.parentElement;
            checkRadio(tr);
            rowChanged(tr, false);
            if (editable) focusCell(td);
        }
        /* ▶列での行選択（セル選択は解除する） */
        function selectRow(tr, focusRadio) {
            if (!tr) return;
            stopEdit();
            clearSel();
            clearRowSelected();
            tr.classList.add('row-selected');
            checkRadio(tr);
            rowChanged(tr, true);
            if (editable && focusRadio) focusNoScroll(tr.querySelector('.row-select-radio'));
        }
        /* 編集開始。typedChar があればその文字で上書き開始。caretEnd=true（F2）は値を残しキャレットを末尾に置く */
        function startEdit(td, typedChar, caretEnd, fromArmed) {
            if (!td) return;
            var inp = textInput(td) || selectEl(td);
            if (!inp || inp.disabled) return;
            /* Esc で編集前の値に戻せるよう、編集開始前の値を記憶する */
            inp.__editOrigValue = inp.value;
            clearRowSelected();
            clearSel();
            editing = inp;
            armed = null;
            if (inp.tagName === 'SELECT') { focusNoScroll(inp); return; }
            inp.removeAttribute('readonly');
            if (typedChar != null) {
                inp.value = typedChar;
                if (!fromArmed) { try { inp.dispatchEvent(new Event('input', { bubbles: true })); } catch (ex) { } }
            }
            /* 待機状態からの入力開始は、入力中の文字（IME変換中を含む）をブラウザに任せるため、フォーカス・キャレットを触らない */
            if (fromArmed) return;
            setTimeout(function () {
                if (editing !== inp) return;
                focusNoScroll(inp);
                if (typedChar != null || caretEnd) { var L = inp.value.length; try { inp.setSelectionRange(L, L); } catch (ex) { } }
                else { try { inp.select(); } catch (ex) { } }
            }, 0);
        }
        /* 待機中の入力欄で入力が始まった：既存の値を消して編集開始（既定の文字入力は止めない） */
        function beginOverwriteFromArmed() {
            if (!armed || !selTd || editing) return false;
            var td = selTd, inp = armed;
            armStarting = true;
            try { startEdit(td, '', false, true); } finally { armStarting = false; }
            if (editing === inp) return true;
            inp.setAttribute('readonly', 'readonly');
            return false;
        }
        /* 編集内容を確定して、同じセルを選択状態（未編集）に戻す */
        function commitToSelected(td) {
            stopEdit();
            selTd = td;
            td.classList.add('cell-selected');
            focusCell(td);
        }
        function moveTo(target) {
            if (!target) return;
            selectTd(target);
            try { target.scrollIntoView({ block: 'nearest', inline: 'nearest' }); } catch (ex) { }
        }
        /* 初期表示の選択：表示中の先頭行の「▶の右隣のセル」をセル選択状態にする（フォーカスは奪わない）。右隣が無い・非表示なら何もしない */
        g.selectInitialCell = function () {
            var row = Array.prototype.filter.call(tbody.rows, function (r) { return isVisibleRow(r) && r.querySelector('.row-select-radio'); })[0];
            var td = row && row.cells[1];
            if (!td || !isNavTd(td)) { clearSel(); return; } // 表示行が無い時は、前の選択（非表示の行のセル）を解除する
            var keep = editable;
            editable = false; // selectTd 内のフォーカス移動（focusCell）を行わない
            try { selectTd(td); } finally { editable = keep; }
        };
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
        /* 【不具合修正 通番1149・1126】VB DataGridView 相当（Home/End/PageUp/PageDown/Ctrl+矢印）用ヘルパー */
        function visibleDataRows() {
            return slice(tbody.rows).filter(function (r) { return isDataRow(r) && isVisibleRow(r); });
        }
        function navTdsOfRow(tr) {
            return tr ? slice(tr.cells).filter(isNavTd) : [];
        }
        function pageStep(tr) {
            var container = table.closest ? table.closest('.grid-container') : null;
            var cH = container ? container.clientHeight : 0;
            var th = table.tHead ? table.tHead.getBoundingClientRect().height : 0;
            var rH = tr ? tr.getBoundingClientRect().height : 0;
            var bodyH = cH - th;
            if (bodyH <= 0 || rH <= 0) return 10;
            return Math.max(1, Math.floor(bodyH / rH));
        }
        function findRowByOffset(tr, delta) {
            var rows = visibleDataRows();
            if (!rows.length) return null;
            var idx = rows.indexOf(tr);
            if (idx < 0) idx = 0;
            var next = Math.max(0, Math.min(rows.length - 1, idx + delta));
            return rows[next] || null;
        }
        function cellAtRowCol(tr, colIdx) {
            if (!tr) return null;
            if (colIdx >= 0 && colIdx < tr.cells.length && isNavTd(tr.cells[colIdx])) return tr.cells[colIdx];
            var tds = navTdsOfRow(tr);
            return tds[0] || null;
        }
        function findTab(td, dir) {
            var h = findHorizontal(td, dir);
            if (h) return h;
            var r = dir > 0 ? td.parentElement.nextElementSibling : td.parentElement.previousElementSibling;
            while (r) {
                if (isVisibleRow(r)) {
                    var cells = slice(r.cells);
                    if (dir < 0) cells.reverse();
                    for (var j = 0; j < cells.length; j++) { if (isNavTd(cells[j])) return cells[j]; }
                }
                r = dir > 0 ? r.nextElementSibling : r.previousElementSibling;
            }
            return null;
        }
        function findRowVertical(tr, dir) {
            var r = dir > 0 ? tr.nextElementSibling : tr.previousElementSibling;
            while (r) {
                if (isVisibleRow(r)) return r;
                r = dir > 0 ? r.nextElementSibling : r.previousElementSibling;
            }
            return null;
        }
        g.clearSelection = function () { stopEdit(); clearSel(); };

        lockAll();

        /* ▶列：行選択（掴みしろの操作は除く） */
        tbody.addEventListener('mousedown', function (e) {
            if (e.button !== 0) return;
            if (e.target.closest && e.target.closest('.row-resizer')) return;
            var td = e.target.closest ? e.target.closest('td') : null;
            if (!td || !tbody.contains(td) || !td.classList.contains('col-select')) return;
            var tr = td.parentElement;
            if (!isDataRow(tr)) return;
            if (editable) e.preventDefault();
            selectRow(tr, true);
        });

        if (!editable) {
            /* 種別A（選択のみ）：データセルのクリックでセル選択（従来どおり click で判定） */
            tbody.addEventListener('click', function (e) {
                var td = e.target.closest ? e.target.closest('td') : null;
                if (!td || !tbody.contains(td) || td.classList.contains('col-select')) return;
                if (!isDataRow(td.parentElement)) return;
                clearRowSelected();
                clearSel();
                selTd = td;
                td.classList.add('cell-selected');
                checkRadio(td.parentElement);
                rowChanged(td.parentElement, false);
            });
            return;
        }

        /* 種別B：1クリック目=セル選択／選択中のセルを再度クリック=編集開始（チェックボックスはクリックで切替） */
        tbody.addEventListener('mousedown', function (e) {
            if (e.button !== 0) return;
            if (e.target.closest && e.target.closest('.row-resizer')) return;
            var td = e.target.closest ? e.target.closest('td') : null;
            if (!isNavTd(td)) return;
            var inp = e.target.closest('input.grid-input[type="text"], select');
            if (inp && inp === editing) return;
            if (inp && td === selTd && !inp.disabled) {
                if (inp.tagName === 'SELECT') { startEdit(td); return; }   /* プルダウンは標準の開閉に任せる */
                e.preventDefault();
                startEdit(td);
                return;
            }
            e.preventDefault();      /* フォーカスを当てない＝1クリック目で勝手に編集しない */
            selectTd(td);
        });

        /* 他の場所（ダイアログを除く）をクリックしたら、編集を確定する。
           セル選択（選択色）は解除しない：VB版の DataGridView は、別のグリッドを操作しても各グリッドの選択表示が残る */
        document.addEventListener('mousedown', function (e) {
            if (table.contains(e.target)) return;
            if (e.target.closest && e.target.closest('dialog')) return;
            stopEdit();
            disarm();
        });

        /* プログラムからフォーカスされた入力欄（入力エラー後のフォーカス戻し等）は、そのセルの編集として扱う */
        table.addEventListener('focusin', function (e) {
            var t = e.target;
            if (!t || !t.matches) return;
            /* Tab キー等でチェックボックスにフォーカスが来た場合は、そのセルを選択状態にする */
            if (t.matches('input[type="checkbox"]')) {
                var ctd = t.closest('td');
                if (isNavTd(ctd) && ctd !== selTd) selectTd(ctd);
                return;
            }
            if (!t.matches('input.grid-input[type="text"]')) return;
            if (t === armed || t === editing || t.disabled) return;
            var td = t.closest('td');
            if (!isNavTd(td)) return;
            startEdit(td, null, true);
        });

        /* 待機中の入力欄に、キー以外（右クリック貼り付け・ドロップ等）で入力されようとした場合の制御 */
        tbody.addEventListener('beforeinput', function (e) {
            if (!armed || e.target !== armed || editing) return;
            var t = e.inputType || '';
            if (t === 'insertText' || t === 'insertCompositionText' || t === 'insertFromPaste' || t === 'insertFromDrop' || t === 'insertReplacementText') {
                if (!beginOverwriteFromArmed() && e.cancelable) e.preventDefault();
                return;
            }
            if (e.cancelable) e.preventDefault();   /* 削除・元に戻す等で待機中の値が変わらないようにする */
        }, true);

        /* チェックボックスにフォーカスがある場合、ブラウザ標準の Space（keyup時の切替）で二重に切り替わらないようにする */
        tbody.addEventListener('keyup', function (e) {
            if ((e.key === ' ' || e.code === 'Space') && e.target.type === 'checkbox' && selTd && selTd.contains(e.target)) e.preventDefault();
        });

        document.addEventListener('keydown', function (e) {
            if (isDialogOpen()) return;
            var act = document.activeElement;
            if (!act || !table.contains(act)) return;

            /* 選択中（待機状態）のテキストセルで入力が始まった：値を消して編集開始し、文字入力はブラウザ／IMEに任せる */
            if (armed && !editing && act === armed) {
                if (e.isComposing || e.keyCode === 229) { beginOverwriteFromArmed(); return; }
                if ((e.ctrlKey || e.metaKey) && !e.altKey) {
                    var ck = String(e.key || '').toLowerCase();
                    if (ck === 'v') { if (!beginOverwriteFromArmed()) e.preventDefault(); return; }
                    if (ck === 'x' || ck === 'z' || ck === 'y') { e.preventDefault(); return; }
                } else if (!e.altKey && typeof e.key === 'string' && e.key.length === 1) {
                    if (!beginOverwriteFromArmed()) e.preventDefault();
                    return;
                }
            }
            if (e.isComposing || e.keyCode === 229) return;
            var key = e.key;

            /* 【不具合修正 通番1149・1126】Ctrl+Home / Ctrl+End / Ctrl+矢印（表の先頭・末尾移動） */
            if (!editing && e.ctrlKey && !e.altKey && !e.metaKey) {
                var isRadioCtrl = !!(act.classList && act.classList.contains('row-select-radio'));
                if (isRadioCtrl || (selTd && tbody.contains(selTd))) {
                    var vRows = visibleDataRows();
                    var firstRow = vRows[0] || null;
                    var lastRow = vRows[vRows.length - 1] || null;
                    if (key === 'Home') {
                        e.preventDefault();
                        var fTds = navTdsOfRow(firstRow);
                        if (fTds.length) moveTo(fTds[0]);
                        return;
                    }
                    if (key === 'End') {
                        e.preventDefault();
                        var lTds = navTdsOfRow(lastRow);
                        if (lTds.length) moveTo(lTds[lTds.length - 1]);
                        return;
                    }
                    if (key === 'ArrowUp' || key === 'ArrowDown') {
                        e.preventDefault();
                        var rDest = key === 'ArrowUp' ? firstRow : lastRow;
                        if (!rDest) return;
                        if (isRadioCtrl) {
                            selectRow(rDest, true);
                            try { rDest.scrollIntoView({ block: 'nearest' }); } catch (ex) { }
                        } else {
                            moveTo(cellAtRowCol(rDest, selTd.cellIndex));
                        }
                        return;
                    }
                    if (!isRadioCtrl && (key === 'ArrowLeft' || key === 'ArrowRight')) {
                        e.preventDefault();
                        var rowTds = navTdsOfRow(selTd.parentElement);
                        if (rowTds.length) moveTo(key === 'ArrowLeft' ? rowTds[0] : rowTds[rowTds.length - 1]);
                        return;
                    }
                }
            }
            if (e.ctrlKey || e.altKey || e.metaKey) return;

            /* ▶列（行選択ラジオ）にフォーカス：↑↓/Enter/PageUp/PageDown/Home/End で行移動、→/Tab で同じ行の先頭データセル、←は何もしない */
            if (act.classList && act.classList.contains('row-select-radio')) {
                var rtr = act.closest('tr');
                if (key === 'ArrowUp' || key === 'ArrowDown' || key === 'Enter'
                        || key === 'PageUp' || key === 'PageDown' || key === 'Home' || key === 'End') {
                    e.preventDefault();
                    var mt = null;
                    if (key === 'Home') { var vr1 = visibleDataRows(); mt = vr1[0] || null; }
                    else if (key === 'End') { var vr2 = visibleDataRows(); mt = vr2[vr2.length - 1] || null; }
                    else if (key === 'PageUp' || key === 'PageDown') mt = findRowByOffset(rtr, (key === 'PageUp' ? -1 : 1) * pageStep(rtr));
                    else mt = findRowVertical(rtr, key === 'ArrowUp' ? -1 : 1);
                    if (mt) {
                        selectRow(mt, true);
                        try { mt.scrollIntoView({ block: 'nearest' }); } catch (ex) { }
                    }
                    return;
                }
                if (key === 'ArrowRight' || (key === 'Tab' && !e.shiftKey)) {
                    e.preventDefault();
                    var first = findHorizontal(act.closest('td'), 1);
                    if (first) moveTo(first);
                    return;
                }
                if (key === 'ArrowLeft' || key === 'Tab' || key === ' ') { e.preventDefault(); return; }
                return;
            }

            if (editing) {
                var etd = editing.closest('td');
                var isSel = editing.tagName === 'SELECT';
                if (key === 'Escape') {
                    e.preventDefault();
                    if (editing.__editOrigValue !== undefined && editing.value !== editing.__editOrigValue) {
                        editing.value = editing.__editOrigValue;
                        try { editing.dispatchEvent(new Event(isSel ? 'change' : 'input', { bubbles: true })); } catch (ex) { }
                    }
                    commitToSelected(etd);
                    return;
                }
                /* 【VB版準拠】編集中のプルダウンの Space は何もしない（ブラウザ既定の「一覧を開く」を止める） */
                if (isSel && key === ' ') { e.preventDefault(); return; }
                /* プルダウン編集中の上下キーはブラウザ標準（選択肢の切替）に任せる。
                   【VB版準拠】←→キーは選択肢を切り替えず、選んだ内容を確定して左右のセルへ移動する（下の移動処理へ進む） */
                if (isSel && (key === 'ArrowUp' || key === 'ArrowDown')) return;
                /* 編集中の左右矢印キー：キャレットが文字の端にある時だけ隣のセルへ移動する（共通仕様5.4.1章）。
                   それ以外はブラウザ標準のキャレット移動に任せる。Shift＋左右は文字の範囲選択に使う */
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
                    if (key === 'Tab') { stopEdit(); return; }   /* グリッド端の Tab はブラウザ標準のフォーカス移動 */
                    e.preventDefault();
                    commitToSelected(etd);                       /* 移動先が無い場合は確定して選択状態のまま */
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
            else if (key === 'Home') {
                var rTds1 = navTdsOfRow(selTd.parentElement);
                target = rTds1[0] || null;
            } else if (key === 'End') {
                var rTds2 = navTdsOfRow(selTd.parentElement);
                target = rTds2[rTds2.length - 1] || null;
            } else if (key === 'PageUp' || key === 'PageDown') {
                var pTr = findRowByOffset(selTd.parentElement, (key === 'PageUp' ? -1 : 1) * pageStep(selTd.parentElement));
                target = cellAtRowCol(pTr, selTd.cellIndex);
            } else if (key === 'Tab') {
                target = findTab(selTd, e.shiftKey ? -1 : 1);
                if (!target) return;
            }
            if (target) { e.preventDefault(); moveTo(target); return; }
            /* Enter・矢印・Home・End・Pageキーで移動先が無い場合は、現在セルを選択状態のままにする（Enter で編集は始めない） */
            if (key === 'Enter' || key.indexOf('Arrow') === 0 || key === 'Home' || key === 'End' || key === 'PageUp' || key === 'PageDown') { e.preventDefault(); return; }

            /* チェックボックスのセル：Space で ON/OFF（押しっぱなしの連続切替はしない。変更不可のチェックは切り替えない） */
            var chk = checkEl(selTd);
            if (chk) {
                if (key === ' ' || key === 'Spacebar' || e.code === 'Space') {
                    e.preventDefault();
                    if (chk.disabled || e.repeat || chk.classList.contains('jikantai-locked')) return;
                    chk.checked = !chk.checked;
                    try { chk.dispatchEvent(new Event('change', { bubbles: true })); } catch (ex) { }
                    return;
                }
                if (key === 'F2' || key === 'Backspace' || key === 'Delete' || key.length === 1) e.preventDefault();
                return;
            }
            /* プルダウンのセル：F2・Space で編集開始（開いた後の操作はブラウザ標準） */
            var sel = selectEl(selTd);
            if (sel) {
                /* 【VB版準拠】Space は一覧を開かずに編集を開始する（キーの自動リピートでは何もしない。無効時は startEdit 側で何もしない） */
                if (key === 'F2' || key === ' ' || e.code === 'Space') { e.preventDefault(); if (key !== 'F2' && e.repeat) return; startEdit(selTd); return; }
                if (key === 'Backspace' || key === 'Delete' || key.length === 1) e.preventDefault();
                return;
            }
            /* 参照列（入力欄の無いセル）は選択のみ */
            if (!textInput(selTd)) return;
            if (key === 'F2') { e.preventDefault(); startEdit(selTd, null, true); return; }
            /* 【不具合修正 通番1149】【VB準拠】非編集セルでの Delete キーでは値を消さない（Backspace のみクリア開始） */
            if (key === 'Delete') { e.preventDefault(); return; }
            if (key === 'Backspace') { e.preventDefault(); startEdit(selTd, ''); return; }
            if (key.length === 1) { e.preventDefault(); startEdit(selTd, key); return; }
        });
    }

    /* ========== 再読み込み・再表示をまたいだ並び替え状態の保持（キー mcm1002uSort） ==========
     * 値は { 画面区分（u1／u2）: { グリッドID: { key, dir } } }。読み出した画面区分の値は1回使ったら削除する。 */
    function readAll() {
        try { var raw = sessionStorage.getItem(SORT_STORAGE_KEY); var o = raw ? JSON.parse(raw) : null; return (o && typeof o === 'object') ? o : {}; }
        catch (e) { return {}; }
    }
    function writeAll(o) {
        try {
            if (Object.keys(o).length) sessionStorage.setItem(SORT_STORAGE_KEY, JSON.stringify(o));
            else sessionStorage.removeItem(SORT_STORAGE_KEY);
        } catch (e) { }
    }
    function collectSort() {
        var part = {};
        grids.forEach(function (g) {
            if (g.sortState && g.sortState.th) part[g.table.id] = { key: g.sortState.th.getAttribute('data-sort-key'), dir: g.sortState.dir };
        });
        return part;
    }

    window.Mcm1002uGrid = {
        setup: function (tableId, options) {
            var table = document.getElementById(tableId);
            if (!table || !table.tBodies[0]) return null;
            options = options || {};
            var g = { table: table, editable: !!options.editable, onRowChange: options.onRowChange || null };
            grids.push(g);
            setupColumns(g);
            setupSort(g);
            setupRowResize(g);
            setupSelection(g);
            /* 並び替えの前に編集中の内容を確定する */
            g.beforeSort = function () { if (g.clearSelection) g.clearSelection(); };
            return g;
        },
        renumber: function (tableId) { var t = document.getElementById(tableId); if (t && t.tBodies[0]) renumber(t); },
        /* 自画面への再表示（PRG）の直前に呼ぶ：表示中の各グリッドの並び替え状態を保存する */
        saveSort: function (screen) {
            var o = readAll();
            var part = collectSort();
            if (Object.keys(part).length) o[screen] = part; else delete o[screen];
            writeAll(o);
        },
        /* 保存された画面区分の値を取り出して削除する */
        takeSort: function (screen) {
            var o = readAll();
            var part = o[screen] || null;
            delete o[screen];
            writeAll(o);
            return part;
        },
        /* 取り出した値を戻す（別の画面区分へ戻る時に引き継ぐため） */
        putSort: function (screen, part) {
            if (!part) return;
            var o = readAll();
            o[screen] = part;
            writeAll(o);
        },
        /* 初期化時に1回だけ呼ぶ：保存された並び替えを読み出して削除し、同じ列・方向で並べ直す */
        restoreSort: function (screen) {
            var part = this.takeSort(screen);
            if (!part) return;
            grids.forEach(function (g) {
                var s = part[g.table.id];
                if (!s || (s.dir !== 'asc' && s.dir !== 'desc') || !g.sortBy) return;
                var th = g.headers.filter(function (h) { return h.getAttribute('data-sort-key') === s.key; })[0];
                if (th) g.sortBy(th, s.dir);
            });
        }
    };
})(window, document);
