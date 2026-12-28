/*
 * 【全画面共通】入力欄の桁数：入力を途中で止めず、セルを離れた時に桁数チェックエラーを表示して元の値へ戻す
 *   （VB版準拠：VB版の TextBox は MaxLength を指定していない（MCM3004U の対象期間のみ MaxLength=2）。
 *     入力は止めず、フォーカスが外れた時に CPValidateUtilty.IsErrorCell の桁数チェック（FWM_0002E）を行い、
 *     エラーなら BackupValue（入る前の値）へ戻す）。
 *   ・画面の入力欄に付いている maxlength（ブラウザが入力そのものを止める指定）を外し、桁数を data-mcm-maxlen に移す。
 *   ・フォーカスが外れた時、文字数が桁数を超えていれば「{項目名}は{桁数}桁以下で入力してください。」を表示し、
 *     元の値（グリッドの編集開始時の値 → フォーカスを得た時の値 → 画面表示時の値）へ戻す。戻す値も超過なら戻さない。
 *   ・対象外：data-keep-maxlength を付けた欄（VB版で MaxLength を指定している欄）、
 *     日付・年月の欄（VB版は桁数ではなく書式でチェックするため、maxlength を外すだけ）、
 *     画面側の処理で同じ欄のエラーを既に表示・処理した場合（値が戻っている・エラー色が付いている）。
 *   見た目と入力時の動作だけの変更で、送信値・サーバー側の処理は変えない。common.js から読み込む。
 */
(function (window, document) {
    "use strict";
    if (window.__mcmMaxLength) return;
    window.__mcmMaxLength = true;

    var TARGET = 'input:not([type]), input[type="text"], input[type="password"], input[type="search"],'
        + ' input[type="email"], input[type="tel"], input[type="url"], textarea';
    /* 日付・年月の欄（書式チェックの対象。桁数チェックはしない） */
    var DATE_LIKE = '.input-date, .field-date, .field-month, .date-input, .tekiyobiDt, [data-leave-check],'
        + ' [placeholder*="yyyy"], [placeholder*="YYYY"], [title*="yyyy"], [title*="YYYY"]';

    function convert(el) {
        if (!el.hasAttribute("maxlength") || el.hasAttribute("data-keep-maxlength")) return;
        var n = parseInt(el.getAttribute("maxlength"), 10);
        el.removeAttribute("maxlength");
        if (!(n > 0) || n >= 32767) return;               /* 32767 は VB の TextBox 既定値（実質上限なし） */
        if (el.matches(DATE_LIKE) || /(Dt|Dts|Tsuki|Zuki)\d*$/.test(el.name || el.id || "")) return;
        el.setAttribute("data-mcm-maxlen", String(n));
    }
    function convertAll(root) {
        var list = (root || document).querySelectorAll ? (root || document).querySelectorAll("[maxlength]") : [];
        for (var i = 0; i < list.length; i++) { if (list[i].matches(TARGET)) convert(list[i]); }
        if (root && root.nodeType === 1 && root.matches && root.matches("[maxlength]") && root.matches(TARGET)) convert(root);
    }

    function text(node) { return node ? String(node.textContent || "").replace(/\s+/g, " ").trim() : ""; }
    /* Shift_JIS（CP932相当）バイト長を返す。ASCII・半角カナ・¥/‾ は 1byte、その他（全角・サロゲートペア）は 2byte。 */
    function byteLength(s) {
        var str = String(s == null ? "" : s);
        var n = 0;
        for (var i = 0; i < str.length; i++) {
            var c = str.charCodeAt(i);
            if ((c >= 0x00 && c <= 0x7F) || (c >= 0xFF61 && c <= 0xFF9F) || c === 0x00A5 || c === 0x203E) {
                n += 1;
            } else {
                n += 2;
                if (c >= 0xD800 && c <= 0xDBFF && i + 1 < str.length) {
                    var d = str.charCodeAt(i + 1);
                    if (d >= 0xDC00 && d <= 0xDFFF) i++;
                }
            }
        }
        return n;
    }
    /* 項目名：data-label → label 要素 → aria-label → グリッドの見出し → title */
    function labelOf(el) {
        if (el.getAttribute("data-label")) return el.getAttribute("data-label");
        if (el.labels && el.labels.length) {
            var lb = el.labels[0].cloneNode(true);
            Array.prototype.forEach.call(lb.querySelectorAll("input, select, textarea"), function (c) { c.remove(); });
            var t = text(lb);
            if (t) return t;
        }
        var wrap = el.closest("label");
        if (wrap) {
            var sp = wrap.querySelector("span");
            if (sp && text(sp)) return text(sp);
        }
        if (el.getAttribute("aria-label")) return el.getAttribute("aria-label");
        var td = el.closest("td");
        var table = td ? td.closest("table") : null;
        if (td && table && table.tHead) {
            var hr = table.tHead.rows[table.tHead.rows.length - 1];
            var th = hr ? hr.cells[td.cellIndex] : null;
            if (th) {
                var thc = th.cloneNode(true);
                Array.prototype.forEach.call(thc.querySelectorAll(".sort-indicator, .col-resizer"), function (c) { c.remove(); });
                if (text(thc)) return text(thc);
            }
        }
        return el.getAttribute("title") || "入力値";
    }
    function origOf(el) {
        if (el.__editOrigValue !== undefined && el.__editOrigValue !== null) return String(el.__editOrigValue);
        if (el.__mcmLenBackup !== undefined && el.__mcmLenBackup !== null) return String(el.__mcmLenBackup);
        return String(el.defaultValue == null ? "" : el.defaultValue);
    }
    function showError(msg) {
        if (window.McmNotifications && typeof window.McmNotifications.error === "function") { window.McmNotifications.error(msg); return; }
        if (typeof window.showError === "function") { try { window.showError(msg); return; } catch (e) { /* 次の方法で表示 */ } }
        window.alert(msg);
    }

    document.addEventListener("focusin", function (e) {
        var el = e.target;
        if (el && el.hasAttribute && el.hasAttribute("data-mcm-maxlen")) el.__mcmLenBackup = el.value;
    }, true);
    document.addEventListener("focusout", function (e) {
        var el = e.target;
        /* グリッドは編集終了（セル移動のマウス押下時など）で先に読取専用へ戻すため、readOnly でも判定する。
           代わりに、元の値から変わっていない欄（画面表示時の値のまま等）は対象外にする。 */
        if (!el || !el.hasAttribute || !el.hasAttribute("data-mcm-maxlen") || el.disabled) return;
        var n = parseInt(el.getAttribute("data-mcm-maxlen"), 10);
        if (!(byteLength(el.value) > n)) return;
        if (String(el.value) === origOf(el)) return;
        /* 画面側の処理（同じ欄の桁数チェック等）が先に動くよう、少し後で判定する */
        setTimeout(function () {
            if (!document.body.contains(el) || !(byteLength(el.value) > n)) return;   /* 画面側で戻し済み */
            if (el.classList.contains("field-error")) return;                             /* 画面側でエラー表示済み */
            var msg = labelOf(el) + "は" + n + "桁以下で入力してください。";
            var orig = origOf(el);
            if (byteLength(orig) <= n && orig !== el.value) {
                el.value = orig;
                try { el.dispatchEvent(new Event("input", { bubbles: true })); } catch (ev) { /* ignore */ }
            } else {
                el.classList.add("field-error");
            }
            showError(msg);
        }, 0);
    }, true);
    /* 値を直したらエラー色を外す */
    document.addEventListener("input", function (e) {
        var el = e.target;
        if (el && el.hasAttribute && el.hasAttribute("data-mcm-maxlen") && el.classList.contains("field-error")
            && byteLength(el.value) <= parseInt(el.getAttribute("data-mcm-maxlen"), 10)) {
            el.classList.remove("field-error");
        }
    }, true);

    function start() {
        convertAll(document);
        if (window.MutationObserver && document.body) {
            /* 行追加・画面の書き換えで作られた入力欄にも適用する */
            new MutationObserver(function (list) {
                list.forEach(function (m) {
                    if (m.type === "attributes") { if (m.target.matches && m.target.matches(TARGET)) convert(m.target); return; }
                    m.addedNodes.forEach(function (node) { if (node.nodeType === 1) convertAll(node); });
                });
            }).observe(document.body, { childList: true, subtree: true, attributes: true, attributeFilter: ["maxlength"] });
        }
    }
    if (document.readyState === "loading") document.addEventListener("DOMContentLoaded", start);
    else start();
})(window, document);
