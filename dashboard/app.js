"use strict";

const tokenKey = "focusorb.device-token";
const minuteMs = 60_000;
const dayMinutes = 24 * 60;
const svgNamespace = "http://www.w3.org/2000/svg";
const detailPrompt = "Hover over a bar or focus it for details.";
const fullDate = new Intl.DateTimeFormat(undefined, { dateStyle: "medium", timeZone: "UTC" });
const shortDate = new Intl.DateTimeFormat(undefined, { month: "numeric", day: "numeric", timeZone: "UTC" });
const pulseNumber = new Intl.NumberFormat(undefined, { maximumFractionDigits: 1 });

const tokenForm = document.querySelector("#token-form");
const tokenInput = document.querySelector("#device-token");
const rememberInput = document.querySelector("#remember-token");
const forgetButton = document.querySelector("#forget-token");
const retryButton = document.querySelector("#retry");
const statusMessage = document.querySelector("#status");
const dashboard = document.querySelector("#dashboard");
const chart = document.querySelector("#chart");
const svg = document.querySelector("#sleep-chart");
const chartDetail = document.querySelector("#chart-detail");
const nightRows = document.querySelector("#night-rows");

let token = storedToken();
let request;
let chartRows = [];
let chartWidth = 0;

function storedToken() {
    try {
        return sessionStorage.getItem(tokenKey) ?? localStorage.getItem(tokenKey);
    } catch {
        return null;
    }
}

// Without "remember", the token is gone once this tab closes.
function rememberToken(value, keep = false) {
    token = value;
    try {
        sessionStorage.removeItem(tokenKey);
        localStorage.removeItem(tokenKey);
        if (value) (keep ? localStorage : sessionStorage).setItem(tokenKey, value);
    } catch {
        // The dashboard still works for this page if the browser blocks storage.
    }
}

function showStatus(message) {
    statusMessage.hidden = !message;
    statusMessage.textContent = message;
}

function promptForToken(message = "") {
    request?.abort();
    rememberToken(null);
    dashboard.hidden = true;
    chartRows = [];
    document.querySelector("#average-sleep").textContent = "";
    document.querySelector("#nights-recorded").textContent = "";
    svg.replaceChildren();
    nightRows.replaceChildren();
    chartDetail.textContent = detailPrompt;
    forgetButton.hidden = true;
    retryButton.hidden = true;
    tokenInput.value = "";
    tokenForm.hidden = false;
    showStatus(message);
    tokenInput.focus();
}

async function loadNights() {
    request?.abort();
    request = new AbortController();
    const { signal } = request;
    tokenForm.hidden = true;
    forgetButton.hidden = false;
    retryButton.hidden = true;
    dashboard.hidden = true;
    showStatus("Loading sleep data…");

    try {
        const response = await fetch("/api/v1/nights?days=14", {
            headers: { Authorization: `Bearer ${token}`, Accept: "application/json" },
            cache: "no-store",
            redirect: "error",
            signal,
        });
        if (signal.aborted) return;
        if (response.status === 401) {
            promptForToken("The device token was rejected. Enter a valid token to continue.");
            return;
        }
        if (response.status === 403) {
            promptForToken("This token can only upload. Enter a read token to continue.");
            return;
        }
        if (!response.ok) throw new Error(`HTTP ${response.status}`);
        const entries = await response.json();
        if (!signal.aborted) renderDashboard(entries);
    } catch {
        if (signal.aborted) return;
        dashboard.hidden = true;
        showStatus("Couldn’t load sleep data.");
        retryButton.hidden = false;
    }
}

function minutesAsleep(minutes) {
    const hours = Math.floor(minutes / 60);
    return hours ? `${hours} h ${minutes % 60} min` : `${minutes} min`;
}

function clockTime(minutes) {
    const local = ((Math.floor(minutes) % dayMinutes) + dayMinutes) % dayMinutes;
    return `${String(Math.floor(local / 60)).padStart(2, "0")}:${String(local % 60).padStart(2, "0")}`;
}

function pulse(bpm) {
    return bpm == null ? "—" : `${pulseNumber.format(bpm)} bpm`;
}

function displayRow({ date, night }) {
    const midnight = Date.parse(date);
    if (!night) return { midnight, night };

    // Treat the reported local wake date as zero on the clock axis. A bedtime the
    // evening before then has a negative coordinate and appears above midnight.
    const bedtime = (Date.parse(night.start) - midnight) / minuteMs + night.startOffsetS / 60;
    const wakeTime = (Date.parse(night.end) - midnight) / minuteMs + night.endOffsetS / 60;
    const values = [clockTime(bedtime), clockTime(wakeTime), minutesAsleep(night.asleepMinutes),
        pulse(night.hr.avg), pulse(night.hr.min)];
    const [bed, wake, asleep, avg, low] = values;
    const hr = night.hr.samples > 0 ? `Average HR ${avg}. Lowest HR ${low}.` : "No heart-rate samples.";
    const detail = `${fullDate.format(midnight)}. Bedtime ${bed}. Wake time ${wake}. Time asleep ${asleep}. ${hr}`;
    return { midnight, night, bedtime, wakeTime, values, detail };
}

function renderDashboard(entries) {
    chartRows = entries.map(displayRow);
    const recorded = chartRows.filter(row => row.night);
    const total = recorded.reduce((sum, row) => sum + row.night.asleepMinutes, 0);
    document.querySelector("#average-sleep").textContent = recorded.length
        ? minutesAsleep(Math.round(total / recorded.length)) : "—";
    document.querySelector("#nights-recorded").textContent = `${recorded.length} / 14`;

    nightRows.replaceChildren();
    for (const row of chartRows) {
        const tr = document.createElement("tr");
        const date = document.createElement("th");
        date.scope = "row";
        date.textContent = fullDate.format(row.midnight);
        tr.append(date);
        for (const value of row.values ?? ["No night recorded"]) {
            const cell = document.createElement("td");
            cell.textContent = value;
            if (!row.night) cell.colSpan = 5;
            tr.append(cell);
        }
        nightRows.append(tr);
    }

    dashboard.hidden = false;
    chart.hidden = !recorded.length;
    document.querySelector("#night-details").hidden = !chartRows.length;
    showStatus(recorded.length ? "" : "No nights recorded in this period.");
    if (recorded.length) drawChart();
}

function svgElement(name, attributes, label) {
    const element = document.createElementNS(svgNamespace, name);
    for (const [key, value] of Object.entries(attributes)) element.setAttribute(key, value);
    if (label != null) element.textContent = label;
    svg.append(element);
    return element;
}

function drawChart() {
    const width = svg.clientWidth;
    if (!width) return;
    chartWidth = width;
    const height = 285;
    const left = 54;
    const right = width - 14;
    const top = 15;
    const bottom = height - 32;
    const column = (right - left) / chartRows.length;
    const recorded = chartRows.filter(row => row.night);
    const endpoints = recorded.flatMap(row => [row.bedtime, row.wakeTime]);
    const start = Math.floor(Math.min(...endpoints) / 60) * 60;
    const end = Math.max(start + 60, Math.ceil(Math.max(...endpoints) / 60) * 60);
    const step = Math.ceil((end - start) / (8 * 60)) * 60;
    const y = time => top + (time - start) / (end - start) * (bottom - top);

    svg.replaceChildren();
    svg.setAttribute("viewBox", `0 0 ${width} ${height}`);
    chartDetail.textContent = detailPrompt;

    function clockTick(time, showLabel = true) {
        const pos = y(time);
        svgElement("line", { x1: left, x2: right, y1: pos, y2: pos, class: "chart-grid" });
        if (showLabel) {
            svgElement("text", { x: left - 7, y: pos, dy: "0.35em", "text-anchor": "end" }, clockTime(time));
        }
    }

    for (let time = start; time < end; time += step) clockTick(time);
    const lastTick = start + Math.floor((end - start - 1) / step) * step;
    clockTick(end, y(end) - y(lastTick) >= 18);

    let hoveredRow;
    let focusedRow;
    const showDetail = () => { chartDetail.textContent = (hoveredRow ?? focusedRow)?.detail ?? detailPrompt; };
    const labelEvery = Math.max(1, Math.ceil(37 / column));
    chartRows.forEach((row, index) => {
        const x = left + column * (index + 0.5);
        svgElement("line", { x1: x, x2: x, y1: bottom, y2: bottom + 5, class: "chart-tick" });
        if ((chartRows.length - 1 - index) % labelEvery === 0) {
            svgElement("text", { x, y: bottom + 21, "text-anchor": "middle" }, shortDate.format(row.midnight));
        }
        if (!row.night) return;

        const barWidth = Math.min(36, column * 0.68);
        // Offset changes can move the displayed clock back during sleep. Draw between
        // the two clock readings and keep the exact endpoints in the bar's description.
        const bar = svgElement("rect", {
            x: x - barWidth / 2, y: Math.min(y(row.bedtime), y(row.wakeTime)), width: barWidth,
            height: Math.max(2, Math.abs(y(row.wakeTime) - y(row.bedtime))), rx: 3,
            class: "night-bar", tabindex: 0, role: "img", "aria-label": row.detail,
        });
        bar.addEventListener("pointerenter", () => { hoveredRow = row; showDetail(); });
        bar.addEventListener("pointerleave", () => { hoveredRow = null; showDetail(); });
        bar.addEventListener("focus", () => { focusedRow = row; hoveredRow = null; showDetail(); });
        bar.addEventListener("blur", () => { focusedRow = null; showDetail(); });
        bar.addEventListener("click", () => bar.focus());
    });
}

tokenForm.addEventListener("submit", event => {
    event.preventDefault();
    const value = tokenInput.value.trim();
    if (!value) {
        showStatus("Enter a device token.");
        return;
    }
    rememberToken(value, rememberInput.checked);
    tokenInput.value = "";
    loadNights();
});
const signOut = new BroadcastChannel("focusorb.forget-token");
signOut.onmessage = () => promptForToken();
forgetButton.addEventListener("click", () => {
    promptForToken();
    signOut.postMessage("forget");
});
retryButton.addEventListener("click", loadNights);
new ResizeObserver(() => {
    if (!dashboard.hidden && !chart.hidden && svg.clientWidth !== chartWidth) drawChart();
}).observe(chart);

if (token) loadNights();
else promptForToken();
