/*
 * MCM1010U 店舗直契約・解約 グリッド操作
 *
 * 【種別】新MCM共通仕様 5.1章 種別A（選択のみグリッド）。セル編集（5.2章）は適用しない。
 * 【内容】表示・グリッド操作のみ（業務処理・サーバー通信は含まない）。
 *   - 列幅の手動調整（5.8章、最小5px、画面幅に合わせた自動拡大はしない）
 *   - 横スクロール時の列固定（5.7章、data-frozen-cols：▶（行番号）・状態・依頼NO）
 *   - 列見出しクリックによる並び替え（9.1章）と、再表示後の並び替えの引き継ぎ
 *   - 明細行の高さの手動調整（5.8.2章、▶列の下端、最小3px）
 *   - 行選択（▶列）とセル選択の排他、キーボードでの移動（5.1章／5.1.1章、MCM1009U と同じ操作）
 *
 * 契約破棄・依頼NO／契約NO／契約作成の遷移で送る値は、各行の中のリンク（href）・hidden 項目が
 * 持っているため、並び替えで行の順序が変わっても正しい行の値が送られる。
 *
 * ※ cscript による構文チェックのため ES5 の書き方にしている。
 */
(function () {
    'use strict';

    var table = document.getElementById('mcm1010uGrid');
    if (!table) return;
    var container = table.parentElement; // .table-container（スクロール枠）
    var tbody = table.tBodies[0];
    var screenEl = document.querySelector('.mcm1010u-screen');
    var tabId = (screenEl && screenEl.getAttribute('data-tab-id')) || '';
    try {
        if (tabId) {
            sessionStorage.setItem('mcm1010u.tabId', tabId);
        } else {
            tabId = sessionStorage.getItem('mcm1010u.tabId') || 'default';
        }
    } catch (e) {
        if (!tabId) tabId = 'default';
    }
    var isReturn = !!(screenEl && screenEl.getAttribute('data-is-return') === 'true');

    function toArray(list) { return Array.prototype.slice.call(list); }
    function closest(el, selector) {
        return (el && typeof el.closest === 'function') ? el.closest(selector) : null;
    }

    /* ============ 列幅リサイズ＋横スクロール時の列固定（共通仕様5.7章・5.8章／MCM0019U準拠） ============ */
    (function setupColumnResize() {
        var cols = toArray(table.querySelectorAll('colgroup col'));
        if (!cols.length) return;
        function pxOf(col) {
            var w = parseFloat(col.style.width);
            return isNaN(w) ? col.getBoundingClientRect().width : w;
        }
        /* 初期幅は colgroup の値のまま（data-no-fill：画面幅が余っても最終列を広げない） */
        var widths = cols.map(function (c) { return Math.round(pxOf(c)); });

        /*
         * data-frozen-cols：先頭から指定列数を横スクロール時に固定する。
         * 列幅は変更できるため、各固定列の left 値（先行する固定列幅の累積）を列幅の変更に合わせて計算し直す。
         * 列は td／th だけを数える :nth-of-type で指定する。
         */
        var frozen = parseInt(table.getAttribute('data-frozen-cols'), 10) || 0;
        var frozenStyle = null;
        function updateFrozen() {
            if (!frozen) return;
            if (!frozenStyle) { frozenStyle = document.createElement('style'); document.head.appendChild(frozenStyle); }
            var css = '', left = 0;
            for (var i = 0; i < frozen && i < cols.length; i++) {
                css += '#' + table.id + ' tr > th:nth-of-type(' + (i + 1) + '), #' + table.id +
                       ' tr > td:nth-of-type(' + (i + 1) + ') { left: ' + left + 'px; }\n';
                left += widths[i] || 0;
            }
            frozenStyle.textContent = css;
            /* キー移動時のスクロールで、移動先セルが固定列・固定見出しの下に隠れないようにする */
            container.style.scrollPaddingLeft = left + 'px';
            if (table.tHead) container.style.scrollPaddingTop = table.tHead.offsetHeight + 'px';
        }
        function applyWidths() {
            var total = 0;
            widths.forEach(function (w, i) { cols[i].style.width = w + 'px'; total += w; });
            /* table にも合計幅を明示し、ドラッグした列以外の幅が変わらないようにする（5.8.1章） */
            table.style.width = total + 'px';
            updateFrozen();
        }

        var ths = toArray(table.querySelectorAll('thead th'));
        ths.forEach(function (th, idx) {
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
    })();

    /* ============ 列見出しクリックによる並び替え（共通仕様9.1章／MCM0019U・MCM1009U準拠） ============
     * ・表示中の行を DOM 上で並び替える（サーバーへの再検索は行わない）。
     * ・同じ列を続けてクリックすると昇順（▲）・降順（▼）を交互に切り替える。
     * ・data-sort-type：number＝数値、date＝yyyy/MM/dd の文字列比較、未指定＝文字列。空欄は昇順で先頭。
     * ・値が同じ行は並び替え前の順序を保つ。並び替え後、▶列の行番号を 1,2,3... に振り直す。
     * ・検索・契約破棄・他画面からの戻り（re-search）で再表示した時は、直前の並び替えを引き継ぐ。
     */
    var SORT_STORAGE_KEY = 'mcm1010uSort:' + tabId;
    var VIEW_STORAGE_KEY = 'mcm1010uView:' + tabId;
    var VISITED_STORAGE_KEY = 'mcm1010uVisited:' + tabId;
    var sortState = { th: null, dir: null };
    var headers = toArray(table.querySelectorAll('thead th.sortable'));
    var currentSel = { rowIdx: 0, colIdx: 1, rowSelected: false };

    function saveSortBeforeReload() {
        try {
            if (sortState.th) {
                sessionStorage.setItem(SORT_STORAGE_KEY, JSON.stringify({
                    key: sortState.th.getAttribute('data-sort-key'), dir: sortState.dir
                }));
            } else {
                sessionStorage.removeItem(SORT_STORAGE_KEY);
            }
        } catch (ev) { /* sessionStorage が使えない環境では引き継がない */ }
    }
    window.mcm1010uSaveSortBeforeReload = saveSortBeforeReload;

    function loadVisitedKeys() {
        try {
            var raw = sessionStorage.getItem(VISITED_STORAGE_KEY);
            var arr = raw ? JSON.parse(raw) : [];
            return Array.isArray(arr) ? arr : [];
        } catch (ev) { return []; }
    }

    function markLinkVisited(link) {
        if (!link) return;
        link.classList.add('is-visited');
        var key = link.getAttribute('data-visit-key');
        if (!key) return;
        try {
            var arr = loadVisitedKeys();
            if (arr.indexOf(key) === -1) {
                arr.push(key);
                sessionStorage.setItem(VISITED_STORAGE_KEY, JSON.stringify(arr));
            }
        } catch (ev) { /* ignore */ }
    }

    function applyVisitedLinks() {
        var arr = loadVisitedKeys();
        if (!arr.length) return;
        toArray(table.querySelectorAll('a.grid-link[data-visit-key]')).forEach(function (a) {
            if (arr.indexOf(a.getAttribute('data-visit-key')) !== -1) {
                a.classList.add('is-visited');
            }
        });
    }

    function saveViewState() {
        var searchForm = document.querySelector('form.search-area');
        var inputs = {};
        if (searchForm) {
            ['torihikisakiCd', 'torihikisakiNk', 'nonyusakiCd', 'nonyusakiNk', 'supportId', 'plantNk'].forEach(function (id) {
                var el = document.getElementById(id);
                if (el) inputs[id] = el.value;
            });
            ['jotaiMitsumori', 'jotaiKeiyaku', 'jotaiKaiyaku', 'jotaiHaki'].forEach(function (name) {
                var cb = searchForm.querySelector('input[type="checkbox"][name="' + name + '"]');
                if (cb) inputs[name] = !!cb.checked;
            });
        }
        try {
            sessionStorage.setItem(VIEW_STORAGE_KEY, JSON.stringify({
                inputs: inputs,
                scrollTop: container ? container.scrollTop : 0,
                scrollLeft: container ? container.scrollLeft : 0,
                sel: currentSel
            }));
        } catch (ev) { /* ignore */ }
    }

    function clearTabViewAndVisited() {
        try {
            sessionStorage.removeItem(VIEW_STORAGE_KEY);
            sessionStorage.removeItem(VISITED_STORAGE_KEY);
        } catch (ev) { /* ignore */ }
    }

    function readAndClearViewState() {
        try {
            var raw = sessionStorage.getItem(VIEW_STORAGE_KEY);
            sessionStorage.removeItem(VIEW_STORAGE_KEY);
            return raw ? JSON.parse(raw) : null;
        } catch (ev) { return null; }
    }

    function restoreSearchInputs(inputs) {
        if (!inputs) return;
        var searchForm = document.querySelector('form.search-area');
        if (!searchForm) return;
        ['torihikisakiCd', 'torihikisakiNk', 'nonyusakiCd', 'nonyusakiNk', 'supportId', 'plantNk'].forEach(function (id) {
            if (Object.prototype.hasOwnProperty.call(inputs, id)) {
                var el = document.getElementById(id);
                if (el) el.value = inputs[id] == null ? '' : String(inputs[id]);
            }
        });
        ['jotaiMitsumori', 'jotaiKeiyaku', 'jotaiKaiyaku', 'jotaiHaki'].forEach(function (name) {
            if (Object.prototype.hasOwnProperty.call(inputs, name)) {
                var cb = searchForm.querySelector('input[type="checkbox"][name="' + name + '"]');
                if (cb) cb.checked = !!inputs[name];
            }
        });
    }

    (function setupHeaderSort() {
        if (!tbody || !headers.length) return;
        /* 列幅つまみ（.col-resizer）から始まった操作では並び替えない。
           つまみの mousedown は伝播を止めているため、見出し側はキャプチャで判定する */
        var downOnGrip = false;

        function cellValue(tr, idx, type) {
            var td = tr.cells[idx];
            var text = td ? String(td.textContent == null ? '' : td.textContent).trim() : '';
            if (type === 'number') {
                var n = parseFloat(text.replace(/,/g, ''));
                return (text === '' || isNaN(n)) ? Number.NEGATIVE_INFINITY : n;
            }
            return text;
        }
        function compareValues(a, b, type) {
            if (type === 'number') return a < b ? -1 : (a > b ? 1 : 0);
            if (type === 'date') return a < b ? -1 : (a > b ? 1 : 0); // yyyy/MM/dd は文字列比較で日付順になる
            return a.localeCompare(b, 'ja');
        }
        function updateIndicators() {
            headers.forEach(function (th) {
                var ind = th.querySelector('.sort-indicator');
                if (ind) ind.textContent = (th === sortState.th) ? (sortState.dir === 'asc' ? '▲' : '▼') : '';
                th.classList.toggle('sorted', th === sortState.th);
            });
        }
        /* ▶列の行番号（送信しない表示用）を表示順で振り直す */
        function renumberRows() {
            toArray(tbody.querySelectorAll('tr.result-row .row-number')).forEach(function (el, i) {
                el.textContent = String(i + 1);
            });
        }
        function sortBy(th, dir) {
            var type = th.getAttribute('data-sort-type') || 'text';
            var idx = th.cellIndex;
            sortState.th = th;
            sortState.dir = dir;
            var factor = dir === 'asc' ? 1 : -1;
            var keyed = toArray(tbody.querySelectorAll('tr.result-row')).map(function (tr, i) {
                return { tr: tr, v: cellValue(tr, idx, type), i: i };
            });
            keyed.sort(function (a, b) {
                var c = compareValues(a.v, b.v, type);
                return c !== 0 ? c * factor : a.i - b.i;
            });
            var frag = document.createDocumentFragment();
            keyed.forEach(function (k) { frag.appendChild(k.tr); });
            /* 対象外の行（今は無い）は末尾に残す */
            toArray(tbody.rows).forEach(function (tr) {
                if (!tr.classList.contains('result-row')) frag.appendChild(tr);
            });
            tbody.appendChild(frag);
            renumberRows();
            updateIndicators();
        }

        headers.forEach(function (th) {
            th.addEventListener('mousedown', function (e) {
                downOnGrip = !!closest(e.target, '.col-resizer');
            }, true);
            th.addEventListener('click', function (e) {
                if (downOnGrip || closest(e.target, '.col-resizer')) { downOnGrip = false; return; }
                sortBy(th, (sortState.th === th && sortState.dir === 'asc') ? 'desc' : 'asc');
            });
        });

        /* 再表示後の並び替えの復元：保存値は1回使ったら削除する */
        var raw = null;
        try {
            raw = sessionStorage.getItem(SORT_STORAGE_KEY);
            sessionStorage.removeItem(SORT_STORAGE_KEY);
        } catch (ev) { raw = null; }
        if (raw) {
            var saved = null;
            try { saved = JSON.parse(raw); } catch (ev2) { saved = null; }
            if (saved && (saved.dir === 'asc' || saved.dir === 'desc')) {
                var thSaved = headers.filter(function (h) { return h.getAttribute('data-sort-key') === saved.key; })[0];
                if (thSaved) sortBy(thSaved, saved.dir);
            }
        }
    })();

    /*
     * 自画面の再表示につながる操作の直前に並び替え状態を保存する（共通仕様9.1章）。
     *   ・検索（POST /mcm1010u/search → 自画面を描画）
     *   ・契約破棄（POST /mcm1010u/cancel-contract → redirect:/mcm1010u/re-search）
     *     確認ダイアログでキャンセルした場合（onsubmit が false）は defaultPrevented のため保存しない。
     *   ・依頼NO／契約NO／契約作成のリンク（遷移先の戻り先が /mcm1010u/re-search）
     *     Ctrl／Shift 等を押しながらのクリック（別タブ・別ウィンドウ）は自画面が残るため保存しない。
     */
    document.addEventListener('submit', function (e) {
        if (e.defaultPrevented) return;
        var form = e.target;
        if (!form || form.tagName !== 'FORM') return;
        var action = form.getAttribute('action') || '';
        if (/\/mcm1010u\/search(?:[?#]|$)/.test(action)) {
            clearTabViewAndVisited();
            saveSortBeforeReload();
        } else if (/\/mcm1010u\/cancel-contract(?:[?#]|$)/.test(action)) {
            saveSortBeforeReload();
        }
    }, false);
    document.addEventListener('click', function (e) {
        if (e.defaultPrevented) return;
        if (e.button !== 0 || e.ctrlKey || e.shiftKey || e.metaKey || e.altKey) return;
        var link = closest(e.target, '#mcm1010uGrid a.grid-link[href]');
        if (link) {
            var td = closest(link, 'td');
            if (td && tbody && tbody.contains(td)) {
                var rowsNow = toArray(tbody.querySelectorAll('tr.result-row')).filter(function (tr) {
                    return !tr.hidden && tr.style.display !== 'none';
                });
                var rIdx = rowsNow.indexOf(td.parentElement);
                var cIdx = td.parentElement ? toArray(td.parentElement.cells).indexOf(td) : 1;
                if (rIdx >= 0 && cIdx >= 0) {
                    currentSel = { rowIdx: rIdx, colIdx: cIdx, rowSelected: td.classList.contains('row-head') };
                }
            }
            markLinkVisited(link);
            saveViewState();
            saveSortBeforeReload();
        }
    }, false);

    /*
     * ============ 明細行の高さのユーザー手動調整（共通仕様5.8.2章／MCM0019U準拠） ============
     * ▶列セルの下端の掴みしろ（.row-resizer）をドラッグして、その行だけ高さを変える（最小3px、最大なし）。
     * 調整結果は保持しない（再表示で初期の高さ21pxに戻る）。
     */
    (function setupRowResize() {
        var MIN_HEIGHT = 3;
        function ensureResizers() {
            toArray(table.querySelectorAll('tbody td.row-head')).forEach(function (td) {
                if (td.querySelector('.row-resizer')) return;
                var grip = document.createElement('span');
                grip.className = 'row-resizer';
                grip.setAttribute('aria-hidden', 'true');
                td.appendChild(grip);
            });
        }
        ensureResizers();
        if (window.MutationObserver) {
            new MutationObserver(ensureResizers).observe(tbody || table, { childList: true });
        }

        /* 掴みしろの操作で▶列のクリック（行選択）が起きないよう、直後の click を1回だけ止める */
        var suppressClick = false;
        window.addEventListener('click', function (e) {
            if (!suppressClick) return;
            suppressClick = false;
            e.preventDefault();
            e.stopPropagation();
        }, true);
        window.addEventListener('mousedown', function (e) {
            var grip = closest(e.target, '#mcm1010uGrid tbody td.row-head .row-resizer');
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

    /*
     * ============ 行選択・セル選択・キーボード操作・Tab順・初期フォーカス（通番1556〜1559） ============
     * ・初期フォーカス（通番1557）：非戻り時は VB Controls(0) 準拠で取引先名（#torihikisakiNk）。
     * ・Tab 順（通番1558）：取引先コード〜検索ボタン → 一覧セル → 見出し帯「閉じる」→ 取引先コード。
     * ・一覧キー操作（通番1559）：矢印／Ctrl+矢印／Home／End／Ctrl+Home／Ctrl+End／PageUp／PageDown、
     *   Enter（1行下移動）、Space（リンク／破棄ボタン実行、▶列は行選択）、Delete 無効化。
     */
    (function setupSelection() {
        var torihikisakiCdEl = document.getElementById('torihikisakiCd');
        var torihikisakiNkEl = document.getElementById('torihikisakiNk');
        var searchBtnEl = document.querySelector('form.search-area .btn-search');
        var closeBtnEl = document.querySelector('.header a.btn-close');

        function dataRows() {
            if (!tbody) return [];
            return toArray(tbody.querySelectorAll('tr.result-row')).filter(function (tr) {
                return !tr.hidden && tr.style.display !== 'none';
            });
        }

        function focusInitialField() {
            if (isReturn) return;
            if (document.querySelector('.mcm-modal-overlay')) return;
            var notifDlg = document.getElementById('mcmNotificationDialog');
            if (notifDlg && notifDlg.open) return;
            if (torihikisakiNkEl && typeof torihikisakiNkEl.focus === 'function') {
                torihikisakiNkEl.focus();
            }
        }

        function setRovingTabIndex(activeTd) {
            if (!tbody) return;
            toArray(tbody.querySelectorAll('td[tabindex="0"]')).forEach(function (c) { c.tabIndex = -1; });
            if (activeTd) activeTd.tabIndex = 0;
        }

        function getRovingCell() {
            var rows = dataRows();
            if (!rows.length) return null;
            var rIdx = Math.max(0, Math.min(rows.length - 1, currentSel.rowIdx || 0));
            var cells = toArray(rows[rIdx].cells);
            var minCol = currentSel.rowSelected ? 0 : 1;
            var cIdx = Math.max(minCol, Math.min(cells.length - 1, currentSel.colIdx != null ? currentSel.colIdx : 1));
            return cells[cIdx] || cells[1] || cells[0] || null;
        }

        /* Tab 順の橋渡し（0件時も含めて常に有効にする） */
        if (searchBtnEl) {
            searchBtnEl.addEventListener('keydown', function (e) {
                if (e.key === 'Tab' && !e.shiftKey) {
                    var targetCell = getRovingCell();
                    if (targetCell) {
                        e.preventDefault();
                        activate(targetCell, true);
                    } else if (closeBtnEl) {
                        e.preventDefault();
                        closeBtnEl.focus();
                    }
                }
            });
        }
        if (closeBtnEl) {
            closeBtnEl.addEventListener('keydown', function (e) {
                if (e.key !== 'Tab') return;
                if (!e.shiftKey && torihikisakiCdEl) {
                    e.preventDefault();
                    torihikisakiCdEl.focus();
                } else if (e.shiftKey) {
                    var rows = dataRows();
                    if (rows.length) {
                        var lastRow = rows[rows.length - 1];
                        var lastCell = lastRow.cells[lastRow.cells.length - 1];
                        if (lastCell) {
                            e.preventDefault();
                            activate(lastCell, true);
                            return;
                        }
                    }
                    if (searchBtnEl) {
                        e.preventDefault();
                        searchBtnEl.focus();
                    }
                }
            });
        }
        if (torihikisakiCdEl) {
            torihikisakiCdEl.addEventListener('keydown', function (e) {
                if (e.key === 'Tab' && e.shiftKey && closeBtnEl) {
                    e.preventDefault();
                    closeBtnEl.focus();
                }
            });
        }

        if (!tbody) {
            focusInitialField();
            return;
        }

        var restoredView = isReturn ? readAndClearViewState() : null;
        if (restoredView && restoredView.inputs) {
            restoreSearchInputs(restoredView.inputs);
        }
        if (isReturn) {
            applyVisitedLinks();
        }

        if (!dataRows().length) {
            if (restoredView && container) {
                container.scrollTop = restoredView.scrollTop || 0;
                container.scrollLeft = restoredView.scrollLeft || 0;
            }
            focusInitialField();
            return;
        }

        /* キー操作の起点にするため、各セルは tabIndex=-1、内部リンク・ボタンも Tab 停止対象外（-1）にする */
        dataRows().forEach(function (tr) {
            toArray(tr.cells).forEach(function (td) { td.tabIndex = -1; });
            toArray(tr.querySelectorAll('a, button, input')).forEach(function (ctrl) { ctrl.tabIndex = -1; });
        });

        function clearCellActive() {
            toArray(tbody.querySelectorAll('td.cell-active')).forEach(function (c) { c.classList.remove('cell-active'); });
        }
        function clearRowSelected() {
            toArray(tbody.querySelectorAll('tr.selected')).forEach(function (r) {
                r.classList.remove('selected');
                r.setAttribute('aria-selected', 'false');
            });
        }
        function selectRow(tr) {
            clearCellActive();
            clearRowSelected();
            tr.classList.add('selected');
            tr.setAttribute('aria-selected', 'true');
        }
        function selectCell(td) {
            clearRowSelected();
            clearCellActive();
            td.classList.add('cell-active');
        }
        function setActiveRow(tr) {
            toArray(tbody.querySelectorAll('tr.row-active')).forEach(function (r) { if (r !== tr) r.classList.remove('row-active'); });
            if (tr) tr.classList.add('row-active');
        }
        function recordSelection(td) {
            if (!td || !td.parentElement) return;
            var rows = dataRows();
            var rIdx = rows.indexOf(td.parentElement);
            var cIdx = toArray(td.parentElement.cells).indexOf(td);
            if (rIdx >= 0 && cIdx >= 0) {
                currentSel = { rowIdx: rIdx, colIdx: cIdx, rowSelected: td.classList.contains('row-head') };
            }
        }
        function activate(td, focus) {
            setActiveRow(td.parentElement);
            if (td.classList.contains('row-head')) selectRow(td.parentElement);
            else selectCell(td);
            setRovingTabIndex(td);
            recordSelection(td);
            if (focus && document.activeElement !== td) td.focus();
        }
        function gridCell(el) {
            var td = closest(el, 'td');
            return (td && td.parentElement && td.parentElement.classList.contains('result-row') &&
                    tbody.contains(td)) ? td : null;
        }

        // 初期または戻り時の現在行・セル・スクロール復元
        if (restoredView && restoredView.sel) {
            currentSel = restoredView.sel;
            var initCell = getRovingCell();
            if (initCell) {
                activate(initCell, false);
            }
            if (container) {
                container.scrollTop = restoredView.scrollTop || 0;
                container.scrollLeft = restoredView.scrollLeft || 0;
            }
        } else {
            var firstRow = dataRows()[0];
            setActiveRow(firstRow);
            if (firstRow && firstRow.cells[1]) {
                setRovingTabIndex(firstRow.cells[1]);
                currentSel = { rowIdx: 0, colIdx: 1, rowSelected: false };
            }
            focusInitialField();
        }

        /* リンク・ボタンをマウスで押した時は、フォーカス移動による選択変更もしない */
        var pointerOnControl = false;
        tbody.addEventListener('mousedown', function (e) {
            pointerOnControl = !!closest(e.target, 'a, button');
            if (pointerOnControl) setTimeout(function () { pointerOnControl = false; }, 0);
        }, true);

        tbody.addEventListener('click', function (e) {
            if (closest(e.target, 'a, button, .row-resizer')) return;
            var td = gridCell(e.target);
            if (td) activate(td, true);
        });

        /* セルにフォーカスが入った時も選択状態と roving tabindex を同期する */
        tbody.addEventListener('focusin', function (e) {
            if (pointerOnControl) return;
            var td = gridCell(e.target);
            if (td) activate(td, false);
        });

        tbody.addEventListener('keydown', function (e) {
            var td = gridCell(e.target);
            if (!td) return;
            var tr = td.parentElement;
            var rows = dataRows();
            var rowIdx = rows.indexOf(tr);
            var cells = toArray(tr.cells);
            var colIdx = cells.indexOf(td);
            var key = e.key;

            if (key === 'Delete' || key === 'Del') {
                e.preventDefault();
                return;
            }
            if (key === 'Tab') {
                e.preventDefault();
                if (!e.shiftKey) {
                    if (colIdx < cells.length - 1) {
                        activate(cells[Math.max(1, colIdx + 1)], true);
                    } else if (rowIdx < rows.length - 1) {
                        var nextRowCells = toArray(rows[rowIdx + 1].cells);
                        if (nextRowCells[1]) activate(nextRowCells[1], true);
                    } else if (closeBtnEl) {
                        closeBtnEl.focus();
                    }
                } else {
                    if (colIdx > 1) {
                        activate(cells[colIdx - 1], true);
                    } else if (rowIdx > 0) {
                        var prevRowCells = toArray(rows[rowIdx - 1].cells);
                        if (prevRowCells.length) activate(prevRowCells[prevRowCells.length - 1], true);
                    } else if (searchBtnEl) {
                        searchBtnEl.focus();
                    }
                }
                return;
            }
            if (key === 'Enter') {
                e.preventDefault();
                var downRow = rows[Math.min(rows.length - 1, rowIdx + 1)];
                if (downRow) {
                    var downCells = toArray(downRow.cells);
                    var downTd = downCells[colIdx] || downCells[downCells.length - 1];
                    if (downTd) activate(downTd, true);
                }
                return;
            }
            if (key === ' ' || key === 'Spacebar') {
                e.preventDefault();
                if (e.repeat) return;
                var cellLink = td.querySelector('a.grid-link[href]');
                if (cellLink) {
                    recordSelection(td);
                    markLinkVisited(cellLink);
                    saveViewState();
                    saveSortBeforeReload();
                    cellLink.click();
                    return;
                }
                var cellBtn = td.querySelector('button.btn-link-del');
                if (cellBtn) {
                    cellBtn.click();
                    return;
                }
                if (td.classList.contains('row-head')) {
                    selectRow(tr);
                }
                return;
            }
            if (key === 'Home') {
                e.preventDefault();
                var homeRow = e.ctrlKey ? rows[0] : tr;
                if (homeRow && homeRow.cells[1]) activate(homeRow.cells[1], true);
                return;
            }
            if (key === 'End') {
                e.preventDefault();
                var endRow = e.ctrlKey ? rows[rows.length - 1] : tr;
                if (endRow && endRow.cells.length) activate(endRow.cells[endRow.cells.length - 1], true);
                return;
            }
            if (key === 'PageUp' || key === 'PageDown') {
                e.preventDefault();
                var headH = table.tHead ? table.tHead.offsetHeight : 0;
                var rowH = tr.getBoundingClientRect().height || 21;
                var pageStep = Math.max(1, Math.floor(((container ? container.clientHeight : 300) - headH) / rowH));
                var targetRowIdx = key === 'PageUp'
                    ? Math.max(0, rowIdx - pageStep)
                    : Math.min(rows.length - 1, rowIdx + pageStep);
                var pageRow = rows[targetRowIdx];
                if (pageRow) {
                    var pageCells = toArray(pageRow.cells);
                    var pageTd = pageCells[colIdx] || pageCells[pageCells.length - 1];
                    if (pageTd) activate(pageTd, true);
                }
                return;
            }
            if (key === 'ArrowLeft' || key === 'Left') {
                e.preventDefault();
                if (e.ctrlKey) {
                    if (cells[1]) activate(cells[1], true);
                } else if (colIdx > 1) {
                    activate(cells[colIdx - 1], true); // データセルから▶列へは移動しない
                }
                return;
            }
            if (key === 'ArrowRight' || key === 'Right') {
                e.preventDefault();
                if (e.ctrlKey) {
                    activate(cells[cells.length - 1], true);
                } else if (colIdx < cells.length - 1) {
                    activate(cells[colIdx + 1], true);
                }
                return;
            }
            if (key === 'ArrowUp' || key === 'Up' || key === 'ArrowDown' || key === 'Down') {
                e.preventDefault();
                var isUp = (key === 'ArrowUp' || key === 'Up');
                var nextIdx = e.ctrlKey ? (isUp ? 0 : rows.length - 1) : (rowIdx + (isUp ? -1 : 1));
                var next = rows[nextIdx];
                if (!next) return;
                var nextCells = toArray(next.cells);
                var nextTd = nextCells[colIdx] || nextCells[nextCells.length - 1];
                if (nextTd) activate(nextTd, true);
            }
        });
    })();
})();
