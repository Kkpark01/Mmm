/*
 * MCM1009U パック契約・解約
 * 【新MCM共通仕様 5.1章】種別A（選択のみグリッド）を基本としつつ、
 * 【個別要件対応】キーボードでのセル単位の移動・選択を追加している
 * （本画面は編集機能を持たないグリッドのため、5.2章のセル編集は適用しない）。
 *   - 先頭列（▶マーカー）クリック/フォーカス、またはヘッダー以外のセルクリック/
 *     フォーカスで行選択・セル選択。
 *   - ArrowLeft/ArrowRight でセル単位の列移動、ArrowUp/ArrowDown で同じ列位置を
 *     保ったまま行移動、Space で行選択確定。
 *   - リンク・破棄ボタン（<a>/<button>/<form>内）のクリックは選択動作を妨げない。
 * 【新MCM共通仕様 5.8章】見出し列幅のユーザー手動調整（mcm0023u.js準拠）。
 * 【新MCM共通仕様 9.1章】見出しクリックによるソート（個別要件対応）。
 *
 * 【性能改善 A-12／A-13／A-14】1 万件を全件 tr で出力すると描画に約 20 秒かかったため、
 *   一覧データは JSON（1行＝配列。並びは Mcm1009uController#toRowsJson と同じ）で受け取り、
 *   mcm-virtual-table.js で見えている範囲の行だけを作る。
 *   ・行（tr）の構成・class・リンクの URL・契約破棄フォームは、従来のテンプレート（th:each の tr）と同じものを JS で作る。
 *   ・選択（▶・行選択・セル選択）は「何番目のデータか」（DATA の添字）で持ち、行を作り直しても付け直す。
 */
(() => {
    'use strict';

    const table = document.getElementById('mcm1009uGrid');
    if (!table || !table.tBodies[0]) return;
    const tbody = table.tBodies[0];
    const scroller = table.parentElement; // .table-container

    /* ============ 一覧データ（Mcm1009uController#toRowsJson の配列の並び） ============ */
    const F = { JOTAI: 0, IRAI_NO: 1, KJ_ID: 2, JIKANTAI: 3, SHONIN: 4, KEIYAKU_NO: 5, TK_ID: 6, TORI_ID: 7,
        TORI_CD: 8, TORI_NK: 9, NON_CD: 10, NON_NK: 11, SUPPORT_ID: 12, PLANT_NK: 13, PLANT_ID: 14, FUSEI: 15,
        KEIYAKU_DT: 16, KAIYAKU_DT: 17, KYU_NK: 18, KOJO_NK: 19, K_KEIYAKU: 20, K_DEL: 21,
        TK_LOCK: 22, TM_LOCK: 23 };   // 【VB準拠】排他キー（検索時の LASTUPDATE_DT）
    let DATA = [];
    try {
        const el = document.getElementById('mcm1009uRowsData');
        DATA = el ? JSON.parse(el.textContent || '[]') : [];
        if (!Array.isArray(DATA)) DATA = [];
    } catch (e) { DATA = []; }
    const urls = document.getElementById('mcm1009uUrls');
    const URLS = {
        mcm1004u: urls ? urls.dataset.mcm1004u || '' : '',
        mcm1005u: urls ? urls.dataset.mcm1005u || '' : '',
        mcm1006u1: urls ? urls.dataset.mcm1006u1 || '' : ''
    };
    const hasUpdateAuth = !!urls && urls.dataset.hasUpdateAuth === 'true';
    const currentTabId = urls ? (urls.dataset.tabId || '') : '';
    const isReturn = !!urls && urls.dataset.isReturn === 'true';
    if (currentTabId) {
        try { sessionStorage.setItem('mcm1009u.tabId', currentTabId); } catch (e) { /* ignore */ }
    }
    const tabKey = currentTabId || 'default';
    const SORT_STORAGE_KEY = 'mcm1009uSort_' + tabKey;
    const VIEW_STORAGE_KEY = 'mcm1009uView_' + tabKey;
    const VISITED_STORAGE_KEY = 'mcm1009uVisited_' + tabKey;
    const cancelTemplate = document.getElementById('mcm1009uCancelForm');

    const searchForm = document.querySelector('.mcm1009u-screen form.search-area');
    const visitedSet = (() => {
        try {
            const raw = sessionStorage.getItem(VISITED_STORAGE_KEY);
            const arr = raw ? JSON.parse(raw) : [];
            return new Set(Array.isArray(arr) ? arr : []);
        } catch (e) { return new Set(); }
    })();
    function saveVisited() {
        try { sessionStorage.setItem(VISITED_STORAGE_KEY, JSON.stringify([...visitedSet])); } catch (e) { /* ignore */ }
    }
    const visitedKey = (col, d) => col + ':' + (d[F.KJ_ID] == null ? '' : String(d[F.KJ_ID])) + ':' + (d[F.TK_ID] == null ? '' : String(d[F.TK_ID]));

    let pendingView = null;
    if (isReturn) {
        try {
            const raw = sessionStorage.getItem(VIEW_STORAGE_KEY);
            sessionStorage.removeItem(VIEW_STORAGE_KEY);
            if (raw) pendingView = JSON.parse(raw);
        } catch (e) { pendingView = null; }
        if (pendingView && pendingView.search && searchForm) {
            ['torihikisakiCd', 'torihikisakiNk', 'nonyusakiCd', 'nonyusakiNk', 'supportId', 'plantNk'].forEach(n => {
                const el = searchForm.querySelector('input[type="text"][name="' + n + '"]');
                if (el && typeof pendingView.search[n] === 'string') el.value = pendingView.search[n];
            });
            ['jotaiMitsumori', 'jotaiKeiyaku', 'jotaiKaiyaku', 'jotaiHaki'].forEach(n => {
                const cb = searchForm.querySelector('input[type="checkbox"][name="' + n + '"]');
                if (cb && typeof pendingView.search[n] === 'boolean') cb.checked = pendingView.search[n];
            });
        }
    }

    const str = v => v == null ? '' : String(v);
    /* 従来の th:href（@{...(name=${value})}）と同じ形の URL。値が null のパラメーターは名前だけを付ける（Thymeleaf と同じ） */
    function link(base, params) {
        return base + '?' + params.map(p => p[1] == null ? encodeURIComponent(p[0])
            : encodeURIComponent(p[0]) + '=' + encodeURIComponent(String(p[1]))).join('&');
    }

    /* ============ 列幅リサイズ（新MCM共通仕様5.8章 / mcm0023u.js準拠） ============ */
    (function setupColumnResize() {
        const cols = [...table.querySelectorAll('colgroup col')];
        if (!cols.length) return;

        function pxOf(col) {
            const w = parseFloat(col.style.width);
            return isNaN(w) ? col.getBoundingClientRect().width : w;
        }
        // [列幅は常に固定値] HTML側の colgroup に指定した初期幅をそのまま使う。
        // コンテナ幅に合わせて自動フィット（拡大縮小）する処理は行わない。
        // 検索前・検索後で colgroup の初期値は変わらないため、列幅は常に同じ
        // 状態から始まり、以降はユーザーがドラッグした分だけが反映される
        // （＝列幅調整はあくまで個人の手動調整用）。
        const widths = cols.map(c => Math.round(pxOf(c)));
        const container = table.parentElement; // .table-container

        /*
         * data-frozen-cols 指定時は、先頭から指定列数を横スクロール時に固定する（共通仕様5.7章／MCM0019U準拠）。
         * 列幅はユーザーが変更できるため、各固定列の left 値（先行する固定列幅の累積）を列幅の変更に合わせて計算し直す。
         * td／th だけを数える :nth-of-type を使う。
         */
        const frozen = parseInt(table.getAttribute('data-frozen-cols'), 10) || 0;
        let frozenStyle = null;
        function updateFrozen() {
            if (!frozen) return;
            if (!frozenStyle) { frozenStyle = document.createElement('style'); document.head.appendChild(frozenStyle); }
            let css = '', left = 0;
            for (let i = 0; i < frozen && i < cols.length; i++) {
                css += '#' + table.id + ' tr > th:nth-of-type(' + (i + 1) + '), #' + table.id + ' tr > td:nth-of-type(' + (i + 1) + ') { left: ' + left + 'px; }\n';
                left += widths[i] || 0;
            }
            frozenStyle.textContent = css;
            // キー移動時のフォーカス移動で、移動先セルが固定列の下に隠れないようにする
            if (container) container.style.scrollPaddingLeft = left + 'px';
        }

        function applyWidths() {
            let total = 0;
            widths.forEach((w, i) => { cols[i].style.width = w + 'px'; total += w; });
            // [不具合修正] table に width を明示しないと、table-layout:fixed でも
            // ブラウザがコンテナ幅に合わせて列幅を比率で再分配してしまい、
            // 触った列以外の幅まで変わって見える現象が起きる。
            // 列幅合計をテーブル幅として固定し、触った列だけが変わるようにする。
            // （data-no-fill：画面幅が余っても最終列を広げない。本画面は元から広げない作り）
            table.style.width = total + 'px';
            updateFrozen();
        }

        const ths = [...table.querySelectorAll('thead th')];
        ths.forEach((th, idx) => {
            const handle = document.createElement('span');
            handle.className = 'col-resizer';
            th.appendChild(handle);
            let startX = 0, startW = 0;

            function onMove(ev) {
                const x = ev.touches ? ev.touches[0].clientX : ev.clientX;
                // 列の最小幅は5px（共通仕様5.8章／VB版 DataGridView の既定 MinimumWidth に合わせる）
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

    /* ============ 行（従来の th:each の tr と同じ構成） ============ */
    /* 選択の状態。active＝▶の行（VB版 CurrentRow）、mode：'row'＝行選択（グレー）、'cell'＝セル選択、''＝▶のみ */
    let sel = { active: -1, mode: '', cell: -1 };
    function applySelection(tr, i) {
        const on = sel.active === i;
        tr.classList.toggle('row-active', on);
        tr.classList.toggle('selected', on && sel.mode === 'row');
        tr.setAttribute('aria-selected', on && sel.mode === 'row' ? 'true' : 'false');
        for (let k = 0; k < tr.cells.length; k++) {
            tr.cells[k].classList.toggle('cell-active', on && sel.mode === 'cell' && k === sel.cell);
        }
    }
    function td(text) {
        const c = document.createElement('td');
        if (text != null) c.textContent = text;
        return c;
    }
    function anchor(text, href, vKey) {
        const a = document.createElement('a');
        a.className = 'grid-link';
        a.setAttribute('href', href);
        a.textContent = text;
        if (vKey) {
            a.dataset.visitKey = vKey;
            if (visitedSet.has(vKey)) a.classList.add('is-visited');
        }
        return a;
    }
    function renderRow(i, position) {
        const d = DATA[i], tr = document.createElement('tr');
        tr.className = 'result-row';
        // ▶（行番号）。行の高さ調整の掴みしろ（.row-resizer）もここで付ける
        let c = td();
        c.className = 'row-head';
        const inner = document.createElement('div'); inner.className = 'row-head-inner';
        const p = document.createElement('span'); p.className = 'row-pointer'; p.setAttribute('aria-hidden', 'true'); p.textContent = '▶';
        const n = document.createElement('span'); n.className = 'row-number'; n.textContent = String(position + 1);
        inner.append(p, n); c.appendChild(inner);
        const grip = document.createElement('span'); grip.className = 'row-resizer'; grip.setAttribute('aria-hidden', 'true'); c.appendChild(grip);
        tr.appendChild(c);

        tr.appendChild(td(str(d[F.JOTAI])));
        c = td();                                                           // 依頼NO → MCM1004U
        if (d[F.IRAI_NO] != null) c.appendChild(anchor(str(d[F.IRAI_NO]), link(URLS.mcm1004u, [['tmKeiyakujikanId', d[F.KJ_ID]], ['tabId', currentTabId]]), visitedKey('irai', d)));
        tr.appendChild(c);
        tr.appendChild(td(str(d[F.JIKANTAI])));
        tr.appendChild(td(str(d[F.SHONIN])));
        c = td();                                                           // 契約NO → MCM1005U
        if (d[F.KEIYAKU_NO] != null && str(d[F.KEIYAKU_NO]).trim() !== '') c.appendChild(anchor(str(d[F.KEIYAKU_NO]), link(URLS.mcm1005u, [
            ['tkKeiyakuId', d[F.TK_ID]], ['tmKeiyakujikanId', d[F.KJ_ID]], ['torihikisakiId', d[F.TORI_ID]],
            ['torihikisakiCd', d[F.TORI_CD]], ['torihikisakiNk', d[F.TORI_NK]], ['nonyusakiCd', d[F.NON_CD]],
            ['nonyusakiNk', d[F.NON_NK]], ['supportId', d[F.SUPPORT_ID]], ['plantNk', d[F.PLANT_NK]], ['plantId', d[F.PLANT_ID]], ['tabId', currentTabId]]), visitedKey('keiyaku', d)));
        tr.appendChild(c);
        tr.appendChild(td(str(d[F.FUSEI])));
        tr.appendChild(td(str(d[F.TORI_NK])));
        tr.appendChild(td(str(d[F.KEIYAKU_DT])));
        tr.appendChild(td(str(d[F.KAIYAKU_DT])));
        tr.appendChild(td(str(d[F.NON_CD])));
        tr.appendChild(td(str(d[F.NON_NK])));
        tr.appendChild(td(str(d[F.KYU_NK])));
        tr.appendChild(td(str(d[F.KOJO_NK])));
        tr.appendChild(td(str(d[F.SUPPORT_ID])));
        tr.appendChild(td(str(d[F.PLANT_NK])));
        if (hasUpdateAuth) {
            c = td(); c.className = 'col-link';                             // 契約作成 → MCM1006U1
            if (d[F.K_KEIYAKU] != null && str(d[F.K_KEIYAKU]).trim() !== '') c.appendChild(anchor(str(d[F.K_KEIYAKU]), link(URLS.mcm1006u1, [
                ['tmKeiyakujikanId', d[F.KJ_ID]], ['torihikisakiId', d[F.TORI_ID]], ['torihikisakiCd', d[F.TORI_CD]],
                ['torihikisakiNk', d[F.TORI_NK]], ['nonyusakiCd', d[F.NON_CD]], ['nonyusakiNk', d[F.NON_NK]],
                ['supportId', d[F.SUPPORT_ID]], ['plantNk', d[F.PLANT_NK]], ['plantId', d[F.PLANT_ID]], ['tabId', currentTabId]]), visitedKey('sakusei', d)));
            tr.appendChild(c);
            c = td(); c.className = 'col-link';                             // 契約破棄（POST + CSRF。ひな形を複製する）
            if (d[F.K_DEL] != null && cancelTemplate) {
                const form = cancelTemplate.content.firstElementChild.cloneNode(true);
                form.querySelector('input[name="tkKeiyakuId"]').value = str(d[F.TK_ID]);
                form.querySelector('input[name="tmKeiyakujikanId"]').value = str(d[F.KJ_ID]);
                // 【VB準拠】排他キー：検索時の LASTUPDATE_DT をそのまま送信する（サーバーで DB の値と比較）
                form.querySelector('input[name="tkLastupdateDt"]').value = str(d[F.TK_LOCK]);
                form.querySelector('input[name="tmLastupdateDt"]').value = str(d[F.TM_LOCK]);
                const tabInput = form.querySelector('input[name="tabId"]');
                if (tabInput) tabInput.value = currentTabId;
                form.querySelector('button').textContent = str(d[F.K_DEL]);
                c.appendChild(form);
            }
            tr.appendChild(c);
        }
        applySelection(tr, i);
        return tr;
    }

    const currentRows = () => [...tbody.querySelectorAll('tr.result-row')];
    // Tab停止（roving tabindex）：現在行の選択セル（無ければ▶列セル）1つだけ tabindex=0。他のセル・リンク・ボタンは -1
    function updateTabStops() {
        const all = currentRows();
        const current = (vt && sel.active >= 0 ? vt.rowOf(sel.active) : null) || all[0] || null;
        const focusIdx = (sel.mode === 'cell' && sel.cell >= 0) ? sel.cell : 0;
        all.forEach(r => {
            r.tabIndex = -1;
            [...r.children].forEach((c, ci) => { c.tabIndex = (r === current && ci === focusIdx) ? 0 : -1; });
            r.querySelectorAll('a, button, input').forEach(el => { el.tabIndex = -1; });
        });
    }
    // onRendered は create の中でも呼ばれるため、先に変数を宣言しておく
    let vt = null;
    if (window.McmVirtualTable) {
        vt = McmVirtualTable.create({ table, scroller, count: DATA.length, renderRow, onRendered: () => updateTabStops() });
    }
    if (!vt) return;

    /*
     * ============ 見出しクリックによるソート（昇順/降順） ============
     * 【個別要件対応】新MCM共通仕様9章は「列ヘッダークリックによる動的ソート機能は
     * 実装しない」方針だが、本画面はユーザー指示により個別要件として実装する。
     * サーバーへの再検索は行わず、一覧データの表示順を並び替えるのみ。比べる値は従来と同じくセルの表示文字列。
     * 昇順=「▲」、降順=「▼」を見出しの右端（.sort-indicator）に表示する。
     * 並び替え後もリンク（href）・破棄フォーム（hidden値）は行のデータから作るため、渡す値は変わらない。
     */
    const SORT_TEXT = {
        jotai: d => str(d[F.JOTAI]), tmIraiNo: d => str(d[F.IRAI_NO]), keiyakujikantai: d => str(d[F.JIKANTAI]),
        shoninjotai: d => str(d[F.SHONIN]), keiyakuNo: d => str(d[F.KEIYAKU_NO]), fusei: d => str(d[F.FUSEI]),
        torihikisakiNk: d => str(d[F.TORI_NK]), keiyakuDt: d => str(d[F.KEIYAKU_DT]), kaiyakuDt: d => str(d[F.KAIYAKU_DT]),
        nonyusakiCd: d => str(d[F.NON_CD]), nonyusakiNk: d => str(d[F.NON_NK]), kyunonyusakiNk: d => str(d[F.KYU_NK]),
        nonyusakikojoNk: d => str(d[F.KOJO_NK]), supportId: d => str(d[F.SUPPORT_ID]), plantNk: d => str(d[F.PLANT_NK])
    };
    function saveViewState() {
        const snapshot = {
            search: {},
            sel: { active: sel.active, mode: sel.mode, cell: sel.cell },
            scrollTop: scroller ? scroller.scrollTop : 0,
            scrollLeft: scroller ? scroller.scrollLeft : 0
        };
        if (searchForm) {
            ['torihikisakiCd', 'torihikisakiNk', 'nonyusakiCd', 'nonyusakiNk', 'supportId', 'plantNk'].forEach(n => {
                const el = searchForm.querySelector('input[type="text"][name="' + n + '"]');
                if (el) snapshot.search[n] = el.value;
            });
            ['jotaiMitsumori', 'jotaiKeiyaku', 'jotaiKaiyaku', 'jotaiHaki'].forEach(n => {
                const cb = searchForm.querySelector('input[type="checkbox"][name="' + n + '"]');
                if (cb) snapshot.search[n] = cb.checked;
            });
        }
        try { sessionStorage.setItem(VIEW_STORAGE_KEY, JSON.stringify(snapshot)); } catch (e) { /* ignore */ }
    }
    (function setupHeaderSort() {
        const headers = [...table.querySelectorAll('thead th.sortable')];
        if (!headers.length) return;

        let sortState = { key: null, dir: null }; // dir: 'asc' | 'desc'

        function sortValue(text, type) {
            text = String(text).trim();
            if (type === 'number') {
                // 金額等の書式（カンマ・￥）を除いて数値として比較する。空欄は昇順で先頭。
                const n = parseFloat(text.replace(/[,，￥¥]/g, ''));
                return (text === '' || isNaN(n)) ? Number.NEGATIVE_INFINITY : n;
            }
            if (type === 'date') {
                // 表示形式は yyyy/MM/dd。未設定（空文字）は最後に来るよう最小値扱い。
                return text === '' ? '' : text.replace(/\//g, '');
            }
            return text;
        }

        function updateIndicators(activeTh) {
            headers.forEach(th => {
                const indicator = th.querySelector('.sort-indicator');
                if (!indicator) return;
                if (th === activeTh) {
                    // 昇順=▲、降順=▼（一般的な並び替えUIの表記に統一）。
                    indicator.textContent = sortState.dir === 'asc' ? '▲' : '▼';
                } else {
                    indicator.textContent = '';
                }
                // ▲▼を表示している列だけ、表示領域ぶん右余白を広げる（共通仕様9.1章）
                th.classList.toggle('sorted', th === activeTh);
            });
        }

        // 指定した見出しの列で、指定した方向（'asc'／'desc'）に並び替える。
        // 先頭の行番号（No）は並び替え後も常に1,2,3...の昇順で振り直す（表示順で作るため）。
        function sortBy(th, dir) {
            const key = th.dataset.sortKey;
            const type = th.dataset.sortType || 'text';
            const getter = SORT_TEXT[key];
            if (!getter) return;
            sortState.dir = dir;
            sortState.key = key;
            const factor = dir === 'asc' ? 1 : -1;
            // 値が同じ行は並び替え前の順序を保つ（元の位置で比較する）
            const keyed = vt.getOrder().map((di, i) => ({ di, v: sortValue(getter(DATA[di]), type), i }));
            keyed.sort((a, b) => {
                if (a.v < b.v) return -1 * factor;
                if (a.v > b.v) return 1 * factor;
                return a.i - b.i;
            });
            vt.setOrder(keyed.map(k => k.di));
            updateIndicators(th);
        }

        // 列幅調整のつまみ（.col-resizer）から始まった操作では並び替えない。
        // つまみの mousedown は伝播を止めているため、見出し側はキャプチャで判定する。
        let downOnGrip = false;
        headers.forEach(th => {
            th.addEventListener('mousedown', e => {
                downOnGrip = !!(e.target.closest && e.target.closest('.col-resizer'));
            }, true);
            th.addEventListener('click', e => {
                if (downOnGrip || e.target.closest('.col-resizer')) { downOnGrip = false; return; }
                const key = th.dataset.sortKey;
                sortBy(th, (sortState.key === key && sortState.dir === 'asc') ? 'desc' : 'asc');
            });
        });

        /*
         * ===== 検索・契約破棄・遷移先からの戻りによる再表示で並び替えの状態を引き継ぐ（共通仕様9.1章） =====
         * 自画面を再表示する操作の直前に並び替え状態を sessionStorage へ保存し、再表示後に同じ列・同じ方向で並び替え直す。
         *   ・検索ボタン（Enter含む）：POST /mcm1009u/search → 自画面を描画
         *   ・契約破棄：POST /mcm1009u/cancel-contract → redirect /mcm1009u/re-search
         *   ・依頼NO／契約NO／契約作成リンク：MCM1004U／MCM1005U／MCM1006U1 へ遷移し、戻ると /mcm1009u/re-search
         * 保存した値は1回使ったら削除する。検索結果を表示する URL（/search・/re-search）以外
         * （メニューからの開き直し等）では並べ直さずに破棄する。
         */
        window.mcm1009uSaveSort = function () {
            try {
                if (sortState.key) sessionStorage.setItem(SORT_STORAGE_KEY, JSON.stringify({ key: sortState.key, dir: sortState.dir }));
                else sessionStorage.removeItem(SORT_STORAGE_KEY);
            } catch (ev) { /* sessionStorage が使えない環境では引き継がない */ }
        };
        if (searchForm) {
            searchForm.addEventListener('submit', e => {
                if (!e.defaultPrevented) {
                    window.mcm1009uSaveSort();
                    visitedSet.clear();
                    try {
                        sessionStorage.removeItem(VIEW_STORAGE_KEY);
                        sessionStorage.removeItem(VISITED_STORAGE_KEY);
                    } catch (ev) { /* ignore */ }
                }
            });
        }
        tbody.addEventListener('click', e => {
            const linkEl = e.target.closest ? e.target.closest('a.grid-link') : null;
            if (linkEl) {
                const linkCell = linkEl.closest('td');
                const linkRow = linkCell ? linkCell.closest('tr.result-row') : null;
                if (linkCell && linkRow) {
                    const idx = vt.indexOf(linkRow);
                    if (idx >= 0) sel = { active: idx, mode: 'cell', cell: linkCell.cellIndex };
                }
                if (linkEl.dataset.visitKey) {
                    visitedSet.add(linkEl.dataset.visitKey);
                    linkEl.classList.add('is-visited');
                    saveVisited();
                }
                saveViewState();
                window.mcm1009uSaveSort();
            }
        });

        let raw = null;
        try { raw = sessionStorage.getItem(SORT_STORAGE_KEY); sessionStorage.removeItem(SORT_STORAGE_KEY); } catch (ev) { raw = null; }
        if (raw && /\/mcm1009u\/(re-)?search\/?$/.test(location.pathname)) {
            let saved = null;
            try { saved = JSON.parse(raw); } catch (ev) { saved = null; }
            if (saved && (saved.dir === 'asc' || saved.dir === 'desc')) {
                const thSaved = headers.find(h => h.dataset.sortKey === saved.key);
                if (thSaved) sortBy(thSaved, saved.dir);
            }
        }
    })();

    /*
     * ============ 明細行の高さのユーザー手動調整（共通仕様5.8.2章／MCM0019U準拠） ============
     * ▶列セル（td.row-head）の下端の掴みしろ（.row-resizer）をドラッグして、その行だけ高さを変える（最小3px、最大なし）。
     * 高さは一覧（mcm-virtual-table.js）側にデータごとに持ち、スクロールで行を作り直しても維持する。
     * 調整結果は保持しない（再表示で初期の高さ21pxに戻る）。
     */
    (function setupRowResize() {
        const MIN_HEIGHT = 3;
        // 掴みしろの操作で▶列のクリック（行選択）が起きないよう、直後の click を1回だけ止める
        let suppressClick = false;
        window.addEventListener('click', e => {
            if (!suppressClick) return;
            suppressClick = false;
            e.preventDefault();
            e.stopPropagation();
        }, true);
        window.addEventListener('mousedown', e => {
            const grip = e.target.closest ? e.target.closest('#mcm1009uGrid tbody td.row-head .row-resizer') : null;
            if (!grip || e.button !== 0) return;
            const tr = grip.closest('tr');
            if (!tr) return;
            const dataIndex = vt.indexOf(tr);
            if (dataIndex < 0) return;
            e.preventDefault();
            e.stopPropagation();
            const startY = e.clientY;
            const startH = tr.getBoundingClientRect().height;
            document.body.classList.add('row-resizing');
            suppressClick = true;
            function onMove(ev) {
                vt.setRowHeight(dataIndex, Math.max(MIN_HEIGHT, Math.round(startH + (ev.clientY - startY))));
            }
            function onUp() {
                document.body.classList.remove('row-resizing');
                document.removeEventListener('mousemove', onMove);
                document.removeEventListener('mouseup', onUp);
                setTimeout(() => { suppressClick = false; }, 0);
            }
            document.addEventListener('mousemove', onMove);
            document.addEventListener('mouseup', onUp);
        }, true);
    })();

    /*
     * ============ 行選択・セル選択・キーボード操作 ============
     * 【新MCM共通仕様 5.1章】種別A（選択のみグリッド）は行選択のみを規定するが、
     * 本画面は編集機能を持たないため5.2章（セル編集）は適用せず、
     * 【個別要件対応】キーボードでのセル単位の移動・選択のみを追加する（セル内容の編集は行わない）。
     *   ・Tab停止（roving tabindex）：現在行（▶の行）の▶列セル1つだけ tabindex=0。行・他のセル・リンク・ボタンは -1
     *   ・▶列にフォーカス：↑↓（Enter）で▶列のまま上下の行へ（行選択）、→（Tab）で同じ行の先頭データセルへ。Enter（行未選択時）は行選択
     *   ・データセルにフォーカス：←→↑↓で隣のセルへ、Enter は1つ下のセルへ、Tab／Shift+Tab は左右のセル（行末・行頭は次行・前行へ）。
     *     グリッドの端の Tab はブラウザ標準のフォーカス移動に任せる
     *   ・Space：リンク・ボタンのあるセルはそのリンク・ボタンを実行、それ以外は行選択
     *   ・選択は td.click()（下の click 処理）で行う
     *   ・上下の移動先がまだ描画されていない行の場合は、その行を描画してから移動する
     */
    /*
     * ============ 初期フォーカス（通番1528）＆ Tab 順制御（通番1529） ============
     */
    const searchBtn = document.querySelector('.mcm1009u-screen .btn-search');
    const closeBtn = document.querySelector('.mcm1009u-screen .header a.btn-close');
    const firstInput = document.getElementById('torihikisakiCd');
    let focusGridFromOutside = null;

    if (!isReturn && !document.querySelector('dialog[open]') && (/\/mcm1009u\/?$/.test(location.pathname) || !DATA.length)) {
        document.getElementById('torihikisakiNk')?.focus();
    }
    if (searchBtn) {
        searchBtn.addEventListener('keydown', e => {
            if (e.key !== 'Tab' || e.shiftKey || e.ctrlKey || e.altKey || e.metaKey || e.isComposing) return;
            e.preventDefault();
            if (DATA.length > 0 && focusGridFromOutside) focusGridFromOutside('start');
            else closeBtn?.focus();
        });
    }
    if (closeBtn) {
        closeBtn.addEventListener('keydown', e => {
            if (e.key !== 'Tab' || e.ctrlKey || e.altKey || e.metaKey || e.isComposing) return;
            e.preventDefault();
            if (e.shiftKey) {
                if (DATA.length > 0 && focusGridFromOutside) focusGridFromOutside('end');
                else searchBtn?.focus();
            } else {
                firstInput?.focus();
            }
        });
    }

    if (!DATA.length) return;

    const isHead = c => c.classList.contains('row-head');
    const dataCells = row => [...row.children].filter(c => !isHead(c));

    // VB Designer: MultiSelect=False（単一選択のみ）。
    // [MCM1003U/MCM2004U準拠] 行頭マーカー（row-head）選択=行選択（全セルグレー+▶）、データセル選択=セル単体選択（グレー）。
    // 【VB版準拠】▶（現在行マーカー＝CurrentRow）は row-active、行選択（グレー＝SelectedRows）は selected で表す。
    function activate(cell, focus) {
        const row = cell.closest('tr');
        const i = vt.indexOf(row);
        if (i < 0) return;
        sel = isHead(cell) ? { active: i, mode: 'row', cell: -1 } : { active: i, mode: 'cell', cell: cell.cellIndex };
        vt.forEachMounted(applySelection);
        updateTabStops();
        if (focus) cell.focus({ preventScroll: true });
    }

    tbody.addEventListener('click', e => {
        if (e.target.closest('a') || e.target.closest('button')) return;
        const cell = e.target.closest('td');
        const row = cell ? cell.closest('tr.result-row') : null;
        if (cell && row && tbody.contains(row)) activate(cell, true);
    });

    if (isReturn && pendingView) {
        if (scroller) {
            scroller.scrollTop = pendingView.scrollTop || 0;
            scroller.scrollLeft = pendingView.scrollLeft || 0;
        }
        vt.render();
        if (pendingView.sel && pendingView.sel.active >= 0 && pendingView.sel.active < DATA.length) {
            sel = {
                active: pendingView.sel.active,
                mode: pendingView.sel.mode || '',
                cell: pendingView.sel.cell ?? -1
            };
        } else {
            sel = { active: vt.dataIndexAt(0), mode: '', cell: -1 };
        }
        vt.forEachMounted(applySelection);
        updateTabStops();
        if (!document.querySelector('dialog[open]') && sel.active >= 0) {
            const restoredRow = vt.rowOf(sel.active);
            if (restoredRow) {
                const target = (sel.mode === 'cell' && sel.cell >= 0) ? restoredRow.children[sel.cell] : restoredRow.children[0];
                target?.focus({ preventScroll: true });
            }
        }
    } else {
        // 初期表示：VB版と同じく先頭行に▶（現在行）だけを付け、セルや行は選択状態にしない（先頭行だけ色が変わらないようにする）。
        // 再表示で並び替えを引き継いだ場合は並び替え後の先頭行
        sel = { active: vt.dataIndexAt(0), mode: '', cell: -1 };
        vt.forEachMounted(applySelection);
        updateTabStops();
    }

    const go = t => {
        if (!t) return;
        t.click();
        t.focus({ preventScroll: true });
        t.scrollIntoView({ block: 'nearest', inline: 'nearest' });
    };
    focusGridFromOutside = pos => {
        if (pos === 'end') {
            const lastDi = vt.dataIndexAt(vt.count() - 1);
            const r = vt.ensureVisible(lastDi, 'nearest');
            if (r) {
                const lc = dataCells(r);
                if (lc.length) go(lc[lc.length - 1]);
            }
            return;
        }
        const di = (sel.active >= 0 && sel.active < DATA.length) ? sel.active : vt.dataIndexAt(0);
        const r = vt.ensureVisible(di, 'nearest');
        if (!r) return;
        if (sel.mode === '') {
            const dc = dataCells(r);
            if (dc.length) { go(dc[0]); return; }
        }
        const idx = (sel.mode === 'cell' && sel.cell >= 0) ? sel.cell : 0;
        const target = r.children[idx] || r.children[0];
        if (target) {
            target.focus({ preventScroll: true });
            try { target.scrollIntoView({ block: 'nearest', inline: 'nearest' }); } catch (ex) { /* ignore */ }
        }
    };
    // d 行先の行（表示順）。描画範囲外の場合はその行を描画して返す
    function neighbor(row, d) {
        const di = vt.dataIndexAt(vt.positionOf(vt.indexOf(row)) + d);
        if (di < 0) return null;
        return vt.rowOf(di) || vt.ensureVisible(di, 'nearest');
    }
    function jumpToPos(pos, colIndex) {
        const cnt = vt.count();
        if (!cnt) return;
        const p = Math.max(0, Math.min(cnt - 1, pos));
        const di = vt.dataIndexAt(p);
        if (di < 0) return;
        const r = vt.ensureVisible(di, 'nearest');
        if (!r) return;
        const target = r.children[colIndex] || r.children[0];
        if (target) go(target);
    }

    document.addEventListener('keydown', e => {
        if (e.altKey || e.metaKey || e.isComposing || e.keyCode === 229) return;
        if (document.querySelector('dialog[open]')) return;
        const cell = e.target.closest ? e.target.closest('td') : null;
        const row = cell ? cell.closest('tr.result-row') : null;
        if (!cell || !row || !tbody.contains(row)) return;
        const key = e.key;
        const ci = cell.cellIndex;

        if (key === 'Delete') { e.preventDefault(); return; }

        if (e.ctrlKey) {
            const cnt = vt.count();
            if (!cnt) return;
            if (key === 'Home') { e.preventDefault(); jumpToPos(0, 1); return; }
            if (key === 'End') { e.preventDefault(); jumpToPos(cnt - 1, row.children.length - 1); return; }
            if (key === 'ArrowUp') { e.preventDefault(); jumpToPos(0, ci); return; }
            if (key === 'ArrowDown') { e.preventDefault(); jumpToPos(cnt - 1, ci); return; }
            if (key === 'ArrowLeft') { e.preventDefault(); go(dataCells(row)[0]); return; }
            if (key === 'ArrowRight') { e.preventDefault(); const dc = dataCells(row); go(dc[dc.length - 1]); return; }
            return;
        }

        if (key === 'PageUp' || key === 'PageDown') {
            e.preventDefault();
            const headEl = table.tHead ? table.tHead.rows[0] : null;
            const headH = headEl ? headEl.offsetHeight : 18;
            const rowH = row.getBoundingClientRect().height || 21;
            const step = Math.max(1, Math.floor(((scroller ? scroller.clientHeight : 300) - headH) / rowH) - 1);
            const curPos = vt.positionOf(vt.indexOf(row));
            jumpToPos(curPos + (key === 'PageUp' ? -step : step), ci);
            return;
        }
        if (key === 'Home' || key === 'End') {
            e.preventDefault();
            const dc = dataCells(row);
            go(key === 'Home' ? dc[0] : dc[dc.length - 1]);
            return;
        }

        if (key === ' ' || key === 'Spacebar') {
            e.preventDefault();
            if (e.repeat) return;
            // リンク・ボタンのあるセルは、そのリンク・ボタンを実行する（契約NO・依頼NO・契約・破棄）
            const act = cell.querySelector('a, button');
            if (act && !act.disabled) { activate(cell, true); act.click(); return; }
            activate(row.children[0], true);   // それ以外は行選択
            return;
        }
        if (isHead(cell)) {
            if (key === 'Enter' && !row.classList.contains('selected')) { e.preventDefault(); cell.click(); return; }
            if (key === 'ArrowUp' || key === 'ArrowDown' || key === 'Enter') {
                e.preventDefault();
                const next = neighbor(row, key === 'ArrowUp' ? -1 : 1);
                if (next) go(next.children[0]);
                return;
            }
            if (key === 'ArrowRight' || (key === 'Tab' && !e.shiftKey)) { e.preventDefault(); go(dataCells(row)[0]); return; }
            if (key === 'Tab' && e.shiftKey) { e.preventDefault(); searchBtn?.focus(); return; }
            if (key === 'ArrowLeft') e.preventDefault();
            return;
        }
        const cells = dataCells(row), j = cells.indexOf(cell);
        let t = null;
        if (key === 'ArrowDown' || key === 'Enter') { const r = neighbor(row, 1); t = r ? r.children[ci] : null; }
        else if (key === 'ArrowUp') { const r = neighbor(row, -1); t = r ? r.children[ci] : null; }
        else if (key === 'ArrowRight') t = cells[j + 1] || null;
        else if (key === 'ArrowLeft') t = cells[j - 1] || null;
        else if (key === 'Tab') {
            const d = e.shiftKey ? -1 : 1;
            t = cells[j + d] || null;
            if (!t) { const r = neighbor(row, d); if (r) { const c = dataCells(r); t = d > 0 ? c[0] : c[c.length - 1]; } }
            if (!t) {
                e.preventDefault();
                if (e.shiftKey) searchBtn?.focus();
                else closeBtn?.focus();
                return;
            }
        } else return;
        e.preventDefault();
        if (t) go(t);   // 移動先が無い場合（端の矢印・Enter）は現在セルのまま
    });
})();
