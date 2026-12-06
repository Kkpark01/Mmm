/* MCM0018U専用。検索結果はデータとして保持し、表示範囲だけ入力要素を作る。 */
(function () {
    'use strict';
    window.createMcm0018VirtualGrid = function (tbody, data, selectedIndex) {
        /* 仮想スクロールにするのは 200件超の時だけ（200件以下は全行を表示する） */
        if (!tbody || !Array.isArray(data) || data.length <= 200) return null;
        const table = tbody.closest('table'), scroller = table.closest('.grid-scroll-parent');
        const prototype = tbody.querySelector('tr').cloneNode(true);
        // 【レイアウト修正】行の高さは 21px（共通仕様5.10。mcm0018u.css の #atsukaikikiGrid tr の height と揃える）。
        const height = 21, overscan = 8, mounted = new Map(), records = new Map();
        const fields = Array.from(prototype.querySelectorAll('[name]'), el => ({
            key: el.name.split('.').pop(), checkbox: el.type === 'checkbox', money: el.classList.contains('money-input')
        }));
        const labels = {};
        for (const [key, id] of Object.entries({seizomakerId: 'searchSeizomakerId', kikibunruiId: 'searchKikibunruiId'})) {
            labels[key] = new Map(Array.from(document.getElementById(id).options, o => [o.value.replace(/\.0+$/, ''), o.textContent]));
        }
        let visible = [], positions = new Map(), frame = null, nextIndex = data.length;
        /*
         * ★行の高さのユーザー手動調整（VB版準拠：行ごとに高さを変えられる）。
         *   調整した高さは records の各行（record.h）に持ち、未調整の行は既定の height（21px）とする。
         *   各行の上端位置は「上の行の高さの累計」（tops）で求める。tops[i] は表示順 i 行目の上端、tops[visible.length] は全体の高さ。
         */
        let tops = [0];
        const heightOf = record => (record && record.h) || height;
        function recomputeTops() {
            tops = new Array(visible.length + 1);
            tops[0] = 0;
            for (let i = 0; i < visible.length; i++) tops[i + 1] = tops[i] + heightOf(visible[i]);
            tbody.style.height = tops[visible.length] + 'px';
        }
        /* 表示順の位置（0始まり）のうち、上端が y 以下の最後の行を返す（二分探索） */
        function posAt(y) {
            let lo = 0, hi = visible.length - 1, ans = 0;
            while (lo <= hi) {
                const mid = (lo + hi) >> 1;
                if (tops[mid] <= y) { ans = mid; lo = mid + 1; } else hi = mid - 1;
            }
            return ans;
        }
        /* 行の高さの表示（調整した行だけ row-resized と --row-h を付ける） */
        function applyHeight(tr, record) {
            if (record && record.h) { tr.classList.add('row-resized'); tr.style.setProperty('--row-h', record.h + 'px'); }
            else { tr.classList.remove('row-resized'); tr.style.removeProperty('--row-h'); }
        }
        // 列見出しの並び替え（sortRows）後の表示順（行インデックスの配列）。null は元の順序（records の登録順）。
        // 表示順だけを持ち、records（登録データ・行インデックス・name）は変更しない。
        let order = null;
        const text = v => v == null ? '' : String(v);
        function clean(v) {
            const s = text(v);
            if (/^[\s\u3000]*(?:<<|<|«|\()?\s*(?:NULL|ヌル)\s*(?:>>|>|»|\))?\s*$/i.test(s)) return '';
            return s.replace(/(?:<<|«|＜＜|‹‹)\s*NULL\s*(?:>>|»|＞＞|››)/gi, '');
        }
        function placeholder(row) { return row.atsukaikikiId == null && (!row.rowStatus || row.rowStatus === 'unchanged'); }
        data.forEach((row, index) => {
            const values = {};
            Object.entries(row).forEach(([key, value]) => { values[key] = clean(value); });
            records.set(index, {index, data: values, placeholder: placeholder(row), removed: false});
        });
        // JSONを別の大きな配列として二重保持しない。
        window.__atsukaikikiRows = null;
        data = null;
        function rebuildPositions() {
            const source = order ? order.map(i => records.get(i)) : Array.from(records.values());
            visible = source.filter(r => r && !r.removed && r.data.rowStatus !== 'deleted');
            positions = new Map(visible.map((r, i) => [r.index, i]));
            recomputeTops();
            table.setAttribute('aria-rowcount', visible.length + 1);
        }
        function createRow(record, reusable) {
            const tr = reusable || prototype.cloneNode(true), d = record.data;
            tr.classList.remove('row-active', 'selected-row', 'new-row');
            tr.removeAttribute('style');
            applyHeight(tr, record);
            tr.dataset.parentIndex = record.index;
            tr.dataset.parentId = text(d.atsukaikikiId);
            if (record.placeholder) { tr.dataset.isNew = 'true'; tr.classList.add('new-row'); }
            else tr.removeAttribute('data-is-new');
            tr.setAttribute('aria-rowindex', (positions.get(record.index) ?? record.index) + 2);
            tr.querySelectorAll('[name]').forEach(el => {
                const key = el.name.split('.').pop(), value = text(d[key]);
                el.name = 'atsukaikikiRows[' + record.index + '].' + key;
                el.classList.remove('field-error');
                el.removeAttribute('data-auto-no');
                if (el.type === 'checkbox') el.checked = value === '1';
                else if (el.tagName === 'SELECT') {
                    const normalized = value.replace(/\.0+$/, '');
                    el.replaceChildren(new Option('', ''));
                    if (normalized) el.add(new Option(labels[key]?.get(normalized) || text(d[key.replace(/Id$/, 'Nk')]), normalized, true, true));
                    el.value = normalized;
                } else {
                    el.value = value;
                    // No欄の「画面表示時の値」（index.html の revertInvalidNo の戻し先）を、複製元の行ではなくこの行の値にする
                    if (key === 'hyojijun') el.defaultValue = value;
                    if (el.matches('input.edit-input')) el.readOnly = true;
                    if (el.classList.contains('money-input') && /^\d+$/.test(value)) el.value = '￥' + value.replace(/\B(?=(\d{3})+(?!\d))/g, ',');
                }
            });
            tr.querySelectorAll('.cell-selected, .cell-error').forEach(c => c.classList.remove('cell-selected', 'cell-error'));
            const dates = tr.querySelectorAll('.col-dt.readonly'), users = tr.querySelectorAll('.col-user.readonly');
            ['createdDt', 'lastupdateDt'].forEach((key, i) => { if (dates[i]) dates[i].textContent = text(d[key]); });
            ['createdBy', 'lastupdateBy'].forEach((key, i) => { if (users[i]) users[i].textContent = text(d[key]); });
            return tr;
        }
        function recordFor(tr) { return records.get(Number(tr.dataset.parentIndex)); }
        function save(tr) {
            const record = recordFor(tr); if (!record) return;
            tr.querySelectorAll('[name]').forEach(el => {
                const key = el.name.split('.').pop();
                record.data[key] = el.type === 'checkbox' ? (el.checked ? '1' : '0') : el.value;
            });
            record.placeholder = tr.dataset.isNew === 'true';
        }
        function sync() { mounted.forEach(save); }
        function render() {
            if (frame !== null) { cancelAnimationFrame(frame); frame = null; }
            const start = Math.max(0, posAt(scroller.scrollTop) - overscan);
            const end = Math.min(visible.length, posAt(scroller.scrollTop + scroller.clientHeight) + 1 + overscan);
            const needed = new Set(visible.slice(start, end).map(r => r.index));
            // 編集中・選択中の1行は残す。フォーカス・必須検査・親子の対応を失わない。
            const active = window.Mcm0018Performance.activeRow(tbody);
            const focused = document.activeElement?.closest('tr');
            for (const row of [active, focused]) {
                if (row && row.parentElement === tbody && positions.has(Number(row.dataset.parentIndex))) needed.add(Number(row.dataset.parentIndex));
            }
            for (const [index, tr] of mounted) {
                if (!needed.has(index)) { save(tr); tr.remove(); mounted.delete(index); }
            }
            const ordered = Array.from(needed).sort((a, b) => positions.get(a) - positions.get(b));
            let anchor = tbody.firstElementChild;
            for (const index of ordered) {
                let tr = mounted.get(index);
                if (!tr) { tr = createRow(records.get(index)); mounted.set(index, tr); }
                tr.style.top = tops[positions.get(index)] + 'px';
                tr.setAttribute('aria-rowindex', positions.get(index) + 2);
                if (tr !== anchor) tbody.insertBefore(tr, anchor);
                else anchor = anchor.nextElementSibling;
            }
        }
        function schedule() { if (frame === null) frame = requestAnimationFrame(render); }
        function ensure(index) {
            const record = records.get(Number(index));
            if (!record || !positions.has(record.index)) return null;
            const top = tops[positions.get(record.index)], h = heightOf(record);
            const viewport = scroller.clientHeight - table.tHead.offsetHeight;
            if (top < scroller.scrollTop) scroller.scrollTop = top;
            else if (top + h > scroller.scrollTop + viewport) scroller.scrollTop = top + h - viewport;
            render();
            return mounted.get(record.index);
        }
        function previous(tr) {
            const pos = positions.get(Number(tr.dataset.parentIndex));
            if (pos == null || pos === 0) return null;
            const record = visible[pos - 1];
            return mounted.get(record.index) || createRow(record);
        }
        function revealInput(input) {
            const row = input?.closest('tr'); if (!row) return input;
            const live = ensure(row.dataset.parentIndex);
            return live ? Array.from(live.querySelectorAll('[name]')).find(el => el.name === input.name) : input;
        }
        tbody.replaceChildren();
        tbody.classList.add('virtual-rows');
        window.Mcm0018Performance.resetGrid(tbody);
        rebuildPositions(); render();
        const selected = records.get(Number(selectedIndex));
        if (selected && !selected.placeholder && positions.has(selected.index)) {
            const tr = mounted.get(selected.index) || createRow(selected);
            if (!mounted.has(selected.index)) { mounted.set(selected.index, tr); tbody.appendChild(tr); tr.style.top = tops[positions.get(selected.index)] + 'px'; }
            window.Mcm0018Performance.markActive(tr);
        }
        scroller.addEventListener('scroll', schedule, {passive: true});
        new ResizeObserver(schedule).observe(scroller);
        return {
            render, sync, previous, revealInput,
            /*
             * 行の高さを変える（index.html の行高さ調整から呼ぶ）。h は px（null で既定の21pxに戻す）。
             * 高さは行データ側（record.h）に持つため、スクロールで行を作り直しても・並び替えても維持される。
             */
            setRowHeight(tr, h) {
                const record = recordFor(tr); if (!record) return;
                record.h = h && h !== height ? h : undefined;
                applyHeight(tr, record);
                recomputeTops();
                render();
            },
            hasChanges() {
                sync();
                return Array.from(records.values()).some(r => !r.removed && (['modified', 'deleted'].includes(r.data.rowStatus) || (!r.placeholder && r.data.rowStatus === 'added')));
            },
            forEachRow(callback) {
                sync();
                // 全件検査では画面外用の1行だけ再利用し、数千行の入力要素を再作成しない。
                let scratch = null;
                for (const record of records.values()) {
                    if (record.removed) continue;
                    let row = mounted.get(record.index);
                    if (!row) { scratch = createRow(record, scratch); row = scratch; }
                    if (callback(row) === false) break;
                }
            },
            payload() {
                sync();
                return Array.from(records.values()).filter(r => !r.removed && !r.placeholder).map(r => {
                    const row = {};
                    fields.forEach(field => {
                        let value = text(r.data[field.key]);
                        if (field.checkbox) value = value === '1' ? '1' : '0';
                        if (field.money) value = value.replace(/[^\d-]/g, '');
                        row[field.key] = value === '' || value === '-' ? null : value;
                    });
                    return row;
                });
            },
            /*
             * 列見出しクリックの並び替え（index.html の setupHeaderSort から呼ぶ。共通仕様9.1章）。
             *   DOM だけを並べ替えると、画面外の行の生成位置（positions）と食い違って表示が崩れるため、
             *   データ配列側で表示順（order）を並べ替えてから、表示範囲の行を作り直す。
             *   key：行データの項目名、type：number／checkbox／未指定（文字列。プルダウンは表示名で比較）、dir：asc／desc。
             *   末尾に連続する新規入力用の行（placeholder）は並べ替えず末尾に残す。値が同じ行は並び替え前の順序を保つ。
             *   登録データ（records）・行インデックス・name は変更しないため、登録・削除・変更判定には影響しない。
             */
            sortRows(key, type, dir) {
                sync();
                const factor = dir === 'desc' ? -1 : 1;
                const all = (order ? order.map(i => records.get(i)) : Array.from(records.values())).filter(Boolean);
                let cut = all.length;
                while (cut > 0 && all[cut - 1].placeholder) cut--;
                const sortValue = record => {
                    const raw = text(record.data[key]);
                    if (type === 'checkbox') return raw === '1' ? 1 : 0;
                    let s = raw;
                    if (labels[key]) {
                        const normalized = raw.replace(/\.0+$/, '');
                        s = normalized ? (labels[key].get(normalized) || text(record.data[key.replace(/Id$/, 'Nk')])) : '';
                    }
                    s = s.trim();
                    if (type === 'number') {
                        const n = parseFloat(s.replace(/[,￥\s]/g, ''));
                        return (s === '' || isNaN(n)) ? Number.NEGATIVE_INFINITY : n;
                    }
                    return s;
                };
                const compare = (a, b) => (type === 'number' || type === 'checkbox') ? (a < b ? -1 : (a > b ? 1 : 0)) : a.localeCompare(b, 'ja');
                const keyed = all.slice(0, cut).map((record, i) => ({record, i, v: sortValue(record)}));
                keyed.sort((a, b) => { const c = compare(a.v, b.v); return c !== 0 ? c * factor : a.i - b.i; });
                order = keyed.map(k => k.record.index).concat(all.slice(cut).map(r => r.index));
                /* 並び替えたら、調整した行の高さは初期値（21px）に戻す */
                records.forEach(r => { r.h = undefined; });
                mounted.forEach((tr, index) => applyHeight(tr, records.get(index)));
                rebuildPositions();
                render();
            },
            neighbor(tr, direction) {
                const pos = positions.get(Number(tr.dataset.parentIndex)), next = visible[pos + direction];
                return next ? ensure(next.index) : null;
            },
            byId(id) {
                const record = visible.find(r => text(r.data.atsukaikikiId) === text(id));
                return record ? ensure(record.index) : null;
            },
            byNoAndName(no, nk) {
                const n = text(no).trim(), name = text(nk).trim();
                const record = visible.find(r =>
                    text(r.data.atsukaikikiId) !== '' &&
                    text(r.data.hyojijun).trim() === n &&
                    text(r.data.atsukaikikiNk).trim() === name
                );
                return record ? ensure(record.index) : null;
            },
            append(tr, clone) {
                save(tr);
                clone.dataset.parentIndex = nextIndex;
                clone.dataset.parentId = '';
                /* 複製で作る新規入力用の行は、複製元の調整した高さを引き継がない */
                applyHeight(clone, null);
                clone.querySelectorAll('[name]').forEach(el => { el.name = el.name.replace(/atsukaikikiRows\[\d+\]/, 'atsukaikikiRows[' + nextIndex + ']'); });
                records.set(nextIndex, {index: nextIndex, data: {}, placeholder: true, removed: false});
                // 並び替え後も新規入力用の行は末尾に置く
                if (order) order.push(nextIndex);
                mounted.set(nextIndex, clone); save(clone); nextIndex++;
                tbody.appendChild(clone); rebuildPositions(); render();
            },
            remove(tr, added) {
                save(tr);
                const record = recordFor(tr); if (!record) return;
                if (added) record.removed = true;
                else record.data.rowStatus = 'deleted';
                window.Mcm0018Performance.markSelected(tbody, null);
                mounted.delete(record.index); tr.remove(); rebuildPositions(); render();
            },
            demote(tr) {
                const record = recordFor(tr);
                if (!record || record.removed || record.placeholder) return false;
                for (const [idx, other] of records) {
                    if (idx === record.index || other.removed || !other.placeholder) continue;
                    const m = mounted.get(idx);
                    if (m && m.contains(document.activeElement)) continue;
                    other.removed = true;
                    if (m) { m.remove(); mounted.delete(idx); }
                }
                record.placeholder = true;
                record.data.rowStatus = '';
                record.data.tempId = '';
                record.data.hyojijun = '';
                const st = tr.querySelector('.row-status-input');
                if (st) st.value = '';
                const tmp = tr.querySelector('input[name$=".tempId"]');
                if (tmp) tmp.value = '';
                tr.setAttribute('data-is-new', 'true');
                tr.classList.add('new-row');
                const noInput = tr.querySelector('.hyojijun-input');
                if (noInput) { noInput.value = ''; noInput.removeAttribute('data-auto-no'); }
                const hDisp = tr.querySelector('.hyojijun-display');
                if (hDisp) hDisp.textContent = '';
                tr.querySelectorAll('.field-error').forEach(el => el.classList.remove('field-error'));
                tr.querySelectorAll('.cell-error').forEach(el => el.classList.remove('cell-error'));
                save(tr);
                if (order) {
                    order = order.filter(i => i !== record.index);
                    order.push(record.index);
                }
                rebuildPositions();
                render();
                return true;
            }
        };
    };
})();
