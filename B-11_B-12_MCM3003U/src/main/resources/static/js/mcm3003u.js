/*
 * MCM3003U 保守点検出力指示
 *
 * ＤＢ登録用データ・作業用リスト出力とも、画面遷移せずに fetch でファイルを取得する。
 * 出力中は（ファイルを受け取ってダウンロードが始まるまで）次のようにする。
 *   ・common.js の読み込み中表示（画面全体の操作を止めるオーバーレイ）を出す
 *   ・出力ボタン2つと「閉じる」を無効にする
 * ※ common.js の fetch 自動表示は応答ヘッダー受信時点で消えるため使わず（mcmNoProgress）、
 *    画面側で表示・非表示を管理する。
 * ※ テンプレート内に直接書くと Thymeleaf のインライン式解釈の影響を受けるため、静的ファイルに分離している。
 */
(function () {
    'use strict';

    function init() {
        const form = document.querySelector('.output-form');
        const dbButton = document.getElementById('dbTorokuyoBtn');
        const listButton = document.getElementById('sagyoyoListBtn');
        const closeLink = document.querySelector('a.btn-close');
        if (!form || !dbButton || !listButton) return;
        const buttons = [dbButton, listButton];
        // ファイル名が取れなかった場合の既定名（VB: CREATE_FILE_NAME）
        const defaultNames = new Map();
        defaultNames.set(dbButton, '定期点検DB登録データ.xlsx');
        defaultNames.set(listButton, '定期点検リスト.xlsx');
        let pending = false;

        /*
         * Tab キーの順番（MCM0016U と同じく、見出し帯の「閉じる」から画面の上から順）：
         *   閉じる → 点検対象月（開始） → 点検対象月（終了） → 全件出力 → 差分出力 → 出力対象日付（開始） → 出力対象日付（終了）
         *   → ＤＢ登録用データ → 作業用リスト出力 → 閉じる（Shift+Tab は逆順）
         * ・「閉じる」は HTML 上は出力ボタンの後ろにあるため、ブラウザ標準の順番にはせずここで移す
         * ・ラジオボタンはブラウザ標準では選択中の方にしか移らないため、全件出力・差分出力の両方に止まるようにする
         *   （フォーカスが移るだけで選択は変えない。選択の切替は矢印キー・Space・クリック）
         * ・無効中のボタン・出力中の「閉じる」は飛ばす
         */
        const tabOrder = [
            closeLink,
            document.getElementById('fromTsuki'),
            document.getElementById('toTsuki'),
            form.querySelector('input[name="syutsuryokuKbn"][value="1"]'),
            form.querySelector('input[name="syutsuryokuKbn"][value="2"]'),
            document.getElementById('sabunFrom'),
            document.getElementById('sabunTo'),
            dbButton,
            listButton
        ].filter(Boolean);
        const canFocus = el => !el.disabled && el.getAttribute('aria-disabled') !== 'true';

        // 画面表示時：点検対象月（開始）にフォーカスを当て、入力済みの値を全選択する（VB版 TextBox のフォーカス時と同じ見た目）
        const fromTsuki = document.getElementById('fromTsuki');
        // （エラー表示のダイアログ等にフォーカスがある時は、そちらを優先して何もしない）
        const act = document.activeElement;
        if (fromTsuki && (!act || act === document.body || act === fromTsuki)) {
            try { fromTsuki.focus({ preventScroll: true }); fromTsuki.select(); } catch (e) { /* 無視 */ }
        }
        document.addEventListener('keydown', function (e) {
            if (e.key !== 'Tab' || e.defaultPrevented || e.altKey || e.ctrlKey || e.metaKey) return;
            const idx = tabOrder.indexOf(e.target);
            if (idx < 0) return;
            const step = e.shiftKey ? -1 : 1;
            for (let n = 1; n < tabOrder.length; n++) {
                const next = tabOrder[(idx + step * n + tabOrder.length) % tabOrder.length];
                if (canFocus(next)) { e.preventDefault(); next.focus(); return; }
            }
        });

        const showProgress = () => { if (window.McmCommon) window.McmCommon.showProgress(); };
        const hideProgress = () => { if (window.McmCommon) window.McmCommon.hideProgress(true); };

        // 出力中は「閉じる」を止める（キーボード操作も含む）。capture で common.js の閉じる処理より先に止める。
        if (closeLink) {
            closeLink.addEventListener('click', function (event) {
                if (!pending) return;
                event.preventDefault();
                event.stopImmediatePropagation();
            }, true);
        }

        // ボタンの click で処理する（submit イベントより確実に押されたボタンを判別できる）。
        buttons.forEach(function (button) {
            button.addEventListener('click', function (event) {
                event.preventDefault();
                output(button);
            });
        });
        // Enter キー等による暗黙送信も画面遷移させず、ＤＢ登録用データとして扱う（フォームの既定送信先と同じ）
        form.addEventListener('submit', function (event) {
            event.preventDefault();
            output(buttons.includes(event.submitter) ? event.submitter : dbButton);
        });

        /*
         * 入力エラーの表示（共通仕様5.9 エラー入力欄背景色）。エラーの原因になった欄をピンクにし、値を変えたら元の色に戻す（MCM3002U と同じ）。
         * サーバーのエラーメッセージ（Mcm3003uService.searchForOutput）は原因の項目名で始まるが、開始・終了のどちらかは含まないため、
         * 画面の入力値から原因の欄を判定する。
         *   ・点検対象月は必ず入力してください。        → 点検対象月（開始・終了）の未入力の欄
         *   ・点検対象月はYYYY/MMの書式で…              → 点検対象月（開始・終了）の書式が誤っている欄
         *   ・出力対象日付は必ず入力してください。      → 出力対象日付（開始・終了）の両方（両方未入力の時のエラー）
         *   ・出力対象日付はYYYY/MM/DDの書式で…        → 出力対象日付（開始・終了）の入力済みで書式が誤っている欄
         */
        const monthInputs = [document.getElementById('fromTsuki'), document.getElementById('toTsuki')].filter(Boolean);
        const dateInputs = [document.getElementById('sabunFrom'), document.getElementById('sabunTo')].filter(Boolean);
        const isBlank = el => String(el.value || '').trim() === '';
        const isValidMonth = v => { const m = /^(\d{4})\/(\d{2})$/.exec(v); return !!m && +m[1] >= 1 && +m[2] >= 1 && +m[2] <= 12; };
        const isValidDate = v => {
            const m = /^(\d{4})\/(\d{2})\/(\d{2})$/.exec(v);
            if (!m || +m[1] < 1) return false;
            const d = new Date(2000, +m[2] - 1, +m[3]);
            d.setFullYear(+m[1]);
            return d.getFullYear() === +m[1] && d.getMonth() === +m[2] - 1 && d.getDate() === +m[3];
        };
        function markErrors(message) {
            const msg = String(message || '');
            const targets = new Set();
            if (msg.indexOf('点検対象月は必ず') === 0) monthInputs.filter(isBlank).forEach(el => targets.add(el));
            else if (msg.indexOf('点検対象月は') === 0) monthInputs.filter(el => !isValidMonth(el.value)).forEach(el => targets.add(el));
            else if (msg.indexOf('出力対象日付は必ず') === 0) dateInputs.forEach(el => targets.add(el));
            else if (msg.indexOf('出力対象日付は') === 0) dateInputs.filter(el => !isBlank(el) && !isValidDate(el.value)).forEach(el => targets.add(el));
            monthInputs.concat(dateInputs).forEach(el => el.classList.toggle('field-error', targets.has(el)));
        }
        monthInputs.concat(dateInputs).forEach(el => el.addEventListener('input', function () {
            el.classList.remove('field-error');
        }));

        async function output(button) {
            if (pending) return;
            // 非活性化の前に送信値を採取する。
            const body = new FormData(form);
            const text = button.textContent;
            pending = true;
            buttons.forEach(b => { b.disabled = true; });
            button.textContent = '出力中…';
            if (closeLink) closeLink.setAttribute('aria-disabled', 'true');
            form.setAttribute('aria-busy', 'true');
            showProgress();
            let errorMessage = null;
            try {
                const response = await fetch(button.formAction || form.action, {
                    mcmNoProgress: true,
                    method: 'POST', body, credentials: 'same-origin', cache: 'no-store',
                    headers: {'X-Requested-With': 'XMLHttpRequest', 'Accept': 'application/json'}
                });
                const type = (response.headers.get('Content-Type') || '').toLowerCase();
                const isExcel = type.includes('application/vnd.openxmlformats-officedocument.spreadsheetml.sheet')
                    || type.includes('application/vnd.ms-excel');
                if (!response.ok || !isExcel) {
                    errorMessage = response.redirected && response.url.includes('/login')
                        ? 'ログインの有効期限が切れました。再度ログインしてください。'
                        : '帳票を出力できませんでした。';
                    if (type.includes('application/json')) {
                        const error = await response.json();
                        if (typeof error.message === 'string' && error.message) errorMessage = error.message;
                    }
                } else {
                    const blob = await response.blob();
                    if (!blob.size) throw new Error('Empty report');
                    const disposition = response.headers.get('Content-Disposition') || '';
                    const encoded = /filename\*=UTF-8''([^;]+)/i.exec(disposition);
                    const filename = encoded ? decodeURIComponent(encoded[1]) : defaultNames.get(button);
                    const url = URL.createObjectURL(blob);
                    const link = document.createElement('a');
                    link.href = url;
                    link.download = filename;
                    document.body.appendChild(link);
                    link.click();
                    link.remove();
                    setTimeout(() => URL.revokeObjectURL(url), 1000);
                }
            } catch (error) {
                errorMessage = '帳票を出力できませんでした。通信状態を確認してください。';
            } finally {
                hideProgress();
                pending = false;
                buttons.forEach(b => { b.disabled = false; });
                button.textContent = text;
                if (closeLink) closeLink.removeAttribute('aria-disabled');
                form.removeAttribute('aria-busy');
            }
            // エラーの原因になった欄をエラーの背景色（共通のピンク）にする（エラーが無ければ全て元の色に戻す）
            markErrors(errorMessage);
            // エラーダイアログは読み込み中表示を消してから出す（オーバーレイの下に隠れないように）
            if (errorMessage) {
                if (window.McmNotifications) await window.McmNotifications.error(errorMessage);
                else window.alert(errorMessage);
            }
        }
    }

    if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', init);
    else init();
})();
