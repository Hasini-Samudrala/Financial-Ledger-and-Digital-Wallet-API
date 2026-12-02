"use strict";

/**
 * In-memory application state.
 * Credentials (User API keys and Admin API key) are NEVER written to localStorage,
 * sessionStorage, cookies, or query parameters.
 */
const state = {
  users: [], // { userId, username, apiKey }
  wallets: [], // { walletId, userId, username, currencyCode, balanceMinor }
  transfers: [], // { transferId, sourceWalletId, destinationWalletId, currencyCode, amountMinor, status, replayed, createdAt }
  activeUsername: "",
  activeUserKey: "",
  adminKey: "",
  ledgerLastWalletId: "",
  ledgerNextCursor: null,
  ledgerLimit: 20,
};

// ---------------- Utility Helpers ----------------

function $(id) {
  return document.getElementById(id);
}

function escapeHtml(value) {
  return String(value ?? "")
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;")
    .replace(/'/g, "&#39;");
}

function formatMinor(amountMinor, currencyCode) {
  if (amountMinor === null || amountMinor === undefined || amountMinor === "") {
    return "--";
  }
  try {
    const minor = BigInt(String(amountMinor));
    const neg = minor < 0n ? "-" : "";
    const abs = minor < 0n ? -minor : minor;
    const major = abs / 100n;
    const frac = String(abs % 100n).padStart(2, "0");
    const symbol = currencyCode === "USD" ? "$" : currencyCode === "INR" ? "₹" : `${currencyCode} `;
    return `${neg}${symbol}${major.toLocaleString("en-US")}.${frac} (${minor} minor)`;
  } catch {
    return `${amountMinor} ${currencyCode || ""}`.trim();
  }
}

function randomKey(prefix) {
  if (window.crypto && typeof window.crypto.randomUUID === "function") {
    return `${prefix}-${window.crypto.randomUUID().slice(0, 12)}`;
  }
  return `${prefix}-${Date.now()}-${Math.floor(Math.random() * 100000)}`;
}

function showGlobalAlert(type, message) {
  const box = $("global-alert");
  box.className = `alert alert-${type}`;
  box.textContent = message;
  box.classList.remove("hidden");
}

function clearGlobalAlert() {
  $("global-alert").classList.add("hidden");
}

function showConfirmModal(title, message) {
  return new Promise((resolve) => {
    const modal = $("confirm-modal");
    $("confirm-title").textContent = title;
    $("confirm-message").textContent = message;
    modal.classList.remove("hidden");

    const okBtn = $("btn-confirm-ok");
    const cancelBtn = $("btn-confirm-cancel");

    function cleanup(result) {
      modal.classList.add("hidden");
      okBtn.removeEventListener("click", onOk);
      cancelBtn.removeEventListener("click", onCancel);
      resolve(result);
    }

    function onOk() {
      cleanup(true);
    }
    function onCancel() {
      cleanup(false);
    }

    okBtn.addEventListener("click", onOk);
    cancelBtn.addEventListener("click", onCancel);
  });
}

async function apiRequest(method, path, { headers = {}, body = undefined } = {}) {
  const start = performance.now();
  const reqHeaders = { ...headers };
  const options = { method, headers: reqHeaders };
  if (body !== undefined) {
    reqHeaders["Content-Type"] = "application/json";
    options.body = JSON.stringify(body);
  }

  let res;
  let rawText = "";
  let data = null;
  try {
    res = await fetch(path, options);
    rawText = await res.text();
    if (rawText) {
      try {
        data = JSON.parse(rawText);
      } catch {
        data = { rawText };
      }
    }
  } catch (err) {
    const durationMs = Math.round((performance.now() - start) * 100) / 100;
    return {
      ok: false,
      status: 0,
      headers: {},
      data: { error: { code: "NETWORK_ERROR", message: err.message || "Network request failed" } },
      rawText: "",
      durationMs,
    };
  }

  const durationMs = Math.round((performance.now() - start) * 100) / 100;
  return {
    ok: res.ok,
    status: res.status,
    headers: {
      idempotentReplayed: res.headers.get("Idempotent-Replayed"),
      retryAfter: res.headers.get("Retry-After"),
    },
    data,
    rawText,
    durationMs,
  };
}

function formatError(res) {
  if (res.data && res.data.error) {
    return `${res.data.error.code}: ${res.data.error.message}`;
  }
  return `HTTP ${res.status}`;
}

function updateOpsInspector(method, path, res) {
  const badge = $("ops-response-badge");
  const meta = $("ops-response-meta");
  const pre = $("ops-response-body");

  badge.textContent = res.ok ? `PASS (${res.status})` : `FAIL (${res.status})`;
  badge.className = `badge ${res.ok ? "badge-pass" : "badge-fail"}`;

  const extras = [];
  if (res.headers.idempotentReplayed) {
    extras.push(`Idempotent-Replayed: ${res.headers.idempotentReplayed}`);
  }
  if (res.headers.retryAfter) {
    extras.push(`Retry-After: ${res.headers.retryAfter}`);
  }
  meta.textContent = `${method} ${path} -> HTTP ${res.status} in ${res.durationMs} ms${extras.length ? " | " + extras.join(" | ") : ""}`;
  pre.textContent = res.data ? JSON.stringify(res.data, null, 2) : (res.rawText || "(empty body)");
}

// ---------------- Session Management ----------------

function syncSessionInputsFromState() {
  $("active-username").value = state.activeUsername;
  $("active-user-key").value = state.activeUserKey;
  $("admin-api-key").value = state.adminKey;
  renderSessionIndicators();
}

function renderSessionIndicators() {
  $("active-user-badge").textContent = state.activeUsername || "None";
  $("admin-key-badge").textContent = state.adminKey ? "Set (in memory)" : "Not Set";

  const userSelect = $("session-user-select");
  const prevUserVal = userSelect.value;
  userSelect.innerHTML = `<option value="">-- Enter manually or register --</option>`;
  state.users.forEach((u) => {
    const opt = document.createElement("option");
    opt.value = u.userId;
    opt.textContent = `${u.username} (${u.userId.slice(0, 8)}...)`;
    userSelect.appendChild(opt);
  });
  if (prevUserVal) {
    userSelect.value = prevUserVal;
  }

  $("session-wallet-count").textContent = String(state.wallets.length);
  const listEl = $("session-wallet-list");
  if (state.wallets.length === 0) {
    listEl.innerHTML = `<li class="muted">No wallets loaded yet.</li>`;
  } else {
    listEl.innerHTML = state.wallets
      .map(
        (w) =>
          `<li><strong>${escapeHtml(w.username || w.userId.slice(0, 8))} · ${escapeHtml(w.currencyCode)}</strong><br>` +
          `Bal: ${escapeHtml(formatMinor(w.balanceMinor, w.currencyCode))}<br>` +
          `<span class="mono">${escapeHtml(w.walletId)}</span></li>`
      )
      .join("");
  }

  document.querySelectorAll("select.wallet-select").forEach((sel) => {
    const prev = sel.value;
    sel.innerHTML = `<option value="">-- Select session wallet --</option>`;
    state.wallets.forEach((w) => {
      const opt = document.createElement("option");
      opt.value = w.walletId;
      opt.textContent = `${w.username || w.userId.slice(0, 8)} (${w.currencyCode}) — ${w.balanceMinor} minor [${w.walletId.slice(0, 8)}...]`;
      sel.appendChild(opt);
    });
    if (prev && state.wallets.some((w) => w.walletId === prev)) {
      sel.value = prev;
    }
  });

  renderDashboardBalancesFromState();
}

function renderDashboardBalancesFromState() {
  const activeLower = state.activeUsername.toLowerCase();
  const activeUser = state.users.find((u) => u.username.toLowerCase() === activeLower);
  for (const currency of ["INR", "USD"]) {
    const balEl = $(currency === "INR" ? "dash-inr-balance" : "dash-usd-balance");
    const metaEl = $(currency === "INR" ? "dash-inr-meta" : "dash-usd-meta");
    if (!state.activeUsername) {
      balEl.textContent = "--";
      metaEl.textContent = `Lookup or create an ${currency} wallet for active user`;
      continue;
    }
    const match = state.wallets.find(
      (w) =>
        w.currencyCode === currency &&
        ((w.username && w.username.toLowerCase() === activeLower) ||
          (activeUser && w.userId === activeUser.userId))
    );
    if (match) {
      balEl.textContent = formatMinor(match.balanceMinor, currency);
      metaEl.textContent = `Wallet ID: ${match.walletId}`;
    }
  }
}

function upsertWallet(wallet, usernameHint = "") {
  const existingIdx = state.wallets.findIndex((w) => w.walletId === wallet.walletId);
  const userMatch = state.users.find((u) => u.userId === wallet.userId);
  const resolvedUsername =
    usernameHint || (userMatch ? userMatch.username : existingIdx >= 0 ? state.wallets[existingIdx].username : "");
  const entry = {
    walletId: wallet.walletId,
    userId: wallet.userId,
    username: resolvedUsername,
    currencyCode: wallet.currencyCode,
    balanceMinor: wallet.balanceMinor,
  };
  if (existingIdx >= 0) {
    state.wallets[existingIdx] = entry;
  } else {
    state.wallets.push(entry);
  }
  renderSessionIndicators();
  renderRecentTransfers();
}

function recordTransfer(tx, replayed) {
  state.transfers.unshift({
    ...tx,
    replayed: Boolean(replayed),
  });
  if (state.transfers.length > 50) {
    state.transfers.pop();
  }
  renderRecentTransfers();
}

function renderRecentTransfers() {
  const tbody = $("dash-recent-transfers");
  const total = state.transfers.length;
  const completed = state.transfers.filter((t) => t.status === "COMPLETED").length;
  const reversed = state.transfers.filter((t) => t.status === "REVERSED").length;
  const replayed = state.transfers.filter((t) => t.replayed).length;

  $("dash-tx-count").textContent = String(total);
  $("dash-tx-meta").textContent = `${completed} completed · ${reversed} reversed · ${replayed} replayed`;

  if (total === 0) {
    tbody.innerHTML = `<tr><td colspan="7" class="muted center">No transfers recorded in this session yet.</td></tr>`;
    return;
  }

  tbody.innerHTML = state.transfers
    .map(
      (t) => `<tr>
        <td class="mono">${escapeHtml(t.transferId)}</td>
        <td class="mono">${escapeHtml(t.sourceWalletId.slice(0, 8))}... &rarr; ${escapeHtml(t.destinationWalletId.slice(0, 8))}...</td>
        <td>${escapeHtml(t.currencyCode)}</td>
        <td>${escapeHtml(formatMinor(t.amountMinor, t.currencyCode))}</td>
        <td><span class="badge ${t.status === "COMPLETED" ? "badge-pass" : "badge-warn"}">${escapeHtml(t.status)}</span></td>
        <td>${t.replayed ? '<span class="badge badge-info">Replayed</span>' : "Original"}</td>
        <td>${escapeHtml(t.createdAt)}</td>
      </tr>`
    )
    .join("");
}

function findUserKeyForWallet(walletId) {
  const wallet = state.wallets.find((w) => w.walletId === walletId);
  if (wallet) {
    const user = state.users.find((u) => u.userId === wallet.userId);
    if (user && user.apiKey) {
      return user.apiKey;
    }
  }
  return state.activeUserKey;
}

// ---------------- Navigation ----------------

const sectionTitles = {
  dashboard: "Dashboard",
  operations: "Wallet Operations",
  concurrency: "Concurrency Testing Lab",
  ledger: "Ledger & Audit Verification",
};

function switchSection(sectionId) {
  document.querySelectorAll(".view-section").forEach((el) => el.classList.remove("active"));
  document.querySelectorAll(".nav-btn").forEach((btn) => btn.classList.remove("active"));

  const target = $(`section-${sectionId}`);
  if (target) {
    target.classList.add("active");
  }
  const activeBtn = document.querySelector(`.nav-btn[data-section="${sectionId}"]`);
  if (activeBtn) {
    activeBtn.classList.add("active");
  }
  $("page-title").textContent = sectionTitles[sectionId] || "Console";
}

// ---------------- Health & Dashboard ----------------

async function checkHealth() {
  const dot = $("health-dot");
  const text = $("health-text");
  const res = await apiRequest("GET", "/health");
  if (res.ok && res.data && res.data.status === "UP") {
    dot.className = "status-indicator up";
    text.textContent = "UP";
  } else {
    dot.className = "status-indicator down";
    text.textContent = res.status ? `ERROR (${res.status})` : "UNREACHABLE";
  }
}

async function refreshDashboardWallets() {
  clearGlobalAlert();
  if (!state.activeUsername || !state.activeUserKey) {
    showGlobalAlert("info", "Enter or register an active username and X-User-API-Key to load dashboard balances.");
    return;
  }

  for (const currency of ["INR", "USD"]) {
    const balEl = $(currency === "INR" ? "dash-inr-balance" : "dash-usd-balance");
    const metaEl = $(currency === "INR" ? "dash-inr-meta" : "dash-usd-meta");
    const path = `/users/${encodeURIComponent(state.activeUsername)}/wallets/${currency}`;
    const res = await apiRequest("GET", path, {
      headers: { "X-User-API-Key": state.activeUserKey },
    });
    if (res.ok && res.data) {
      upsertWallet(res.data, state.activeUsername);
      balEl.textContent = formatMinor(res.data.balanceMinor, currency);
      metaEl.textContent = `Wallet ID: ${res.data.walletId}`;
    } else if (res.status === 404) {
      balEl.textContent = "Not Created";
      metaEl.textContent = `No ${currency} wallet yet for ${state.activeUsername}.`;
    } else {
      balEl.textContent = "Error";
      metaEl.textContent = formatError(res);
    }
  }
}

async function fetchDashboardLedgerSummary() {
  const walletId = $("dash-ledger-wallet-select").value;
  const summaryEl = $("dash-ledger-summary");
  if (!walletId) {
    summaryEl.innerHTML = `<p class="muted">Please select a wallet first.</p>`;
    return;
  }
  const key = findUserKeyForWallet(walletId);
  if (!key) {
    showGlobalAlert("fail", "X-User-API-Key is required to inspect wallet ledger entries.");
    return;
  }

  const res = await apiRequest("GET", `/wallets/${encodeURIComponent(walletId)}/ledger-entries?cursor=0&limit=100`, {
    headers: { "X-User-API-Key": key },
  });
  if (!res.ok || !res.data) {
    summaryEl.innerHTML = `<p class="alert alert-fail">${escapeHtml(formatError(res))}</p>`;
    return;
  }

  const entries = res.data.entries || [];
  let totalDebit = 0n;
  let totalCredit = 0n;
  const txSet = new Set();
  let currency = "";
  entries.forEach((e) => {
    currency = e.currencyCode;
    totalDebit += BigInt(String(e.debitMinor));
    totalCredit += BigInt(String(e.creditMinor));
    txSet.add(e.transactionId);
  });
  const lastSeq = entries.length > 0 ? entries[entries.length - 1].sequenceNo : 0;

  summaryEl.innerHTML = `
    <dl>
      <dt>Entries Returned (first page)</dt><dd>${entries.length}${res.data.nextCursor ? " (more pages available)" : ""}</dd>
      <dt>Distinct Transactions</dt><dd>${txSet.size}</dd>
      <dt>Total Credits</dt><dd>${escapeHtml(formatMinor(totalCredit.toString(), currency))}</dd>
      <dt>Total Debits</dt><dd>${escapeHtml(formatMinor(totalDebit.toString(), currency))}</dd>
      <dt>Latest Sequence #</dt><dd>${lastSeq}</dd>
    </dl>
  `;
}

// ---------------- Wallet Operations ----------------

async function handleRegisterUser(e) {
  e.preventDefault();
  clearGlobalAlert();
  const username = $("reg-username").value.trim();
  const res = await apiRequest("POST", "/users", { body: { username } });
  updateOpsInspector("POST", "/users", res);

  const box = $("reg-result");
  box.classList.remove("hidden");
  if (!res.ok || !res.data) {
    box.innerHTML = `<strong class="badge badge-fail">FAIL</strong> ${escapeHtml(formatError(res))}`;
    showGlobalAlert("fail", formatError(res));
    return;
  }

  const user = res.data;
  state.users.push({ userId: user.userId, username: user.username, apiKey: user.apiKey });
  if ($("reg-set-active").checked) {
    state.activeUsername = user.username;
    state.activeUserKey = user.apiKey;
    syncSessionInputsFromState();
  } else {
    renderSessionIndicators();
  }

  box.innerHTML = `
    <div><span class="badge badge-pass">CREATED</span> User <strong>${escapeHtml(user.username)}</strong></div>
    <div class="mono">userId: ${escapeHtml(user.userId)}</div>
    <div class="warning-inline" style="margin-top:6px;">
      <strong>Save this API key now — returned once only:</strong><br>
      <span class="mono" id="once-api-key">${escapeHtml(user.apiKey)}</span>
    </div>
  `;
  showGlobalAlert("pass", `Registered user ${user.username}. API key held in browser memory for this session.`);
}

async function handleCreateWallet(e) {
  e.preventDefault();
  clearGlobalAlert();
  const username = $("cw-username").value.trim() || state.activeUsername;
  const currencyCode = $("cw-currency").value;
  if (!username || !state.activeUserKey) {
    showGlobalAlert("fail", "Active username and X-User-API-Key are required.");
    return;
  }

  const path = `/users/${encodeURIComponent(username)}/wallets`;
  const res = await apiRequest("POST", path, {
    headers: { "X-User-API-Key": state.activeUserKey },
    body: { currencyCode },
  });
  updateOpsInspector("POST", path, res);

  if (!res.ok || !res.data) {
    showGlobalAlert("fail", formatError(res));
    return;
  }
  upsertWallet(res.data, username);
  showGlobalAlert("pass", `Created ${res.data.currencyCode} wallet (${res.data.walletId}) with balance 0.`);
}

async function handleFundWallet(e) {
  e.preventDefault();
  clearGlobalAlert();
  const walletId = $("fund-wallet-id").value.trim();
  const currencyCode = $("fund-currency").value;
  const amountMinor = Number($("fund-amount").value);

  if (!state.adminKey) {
    showGlobalAlert("fail", "X-Admin-API-Key is required in the Session Keys panel to fund wallets.");
    return;
  }
  if (!Number.isInteger(amountMinor) || amountMinor <= 0) {
    showGlobalAlert("fail", "Funding amount must be a positive integer in minor units.");
    return;
  }

  const confirmed = await showConfirmModal(
    "Confirm Admin Funding",
    `Fund wallet ${walletId}\nAmount: ${formatMinor(amountMinor, currencyCode)}\nEndpoint: POST /admin/funding`
  );
  if (!confirmed) return;

  const res = await apiRequest("POST", "/admin/funding", {
    headers: { "X-Admin-API-Key": state.adminKey },
    body: { walletId, amountMinor, currencyCode },
  });
  updateOpsInspector("POST", "/admin/funding", res);

  if (!res.ok || !res.data) {
    showGlobalAlert("fail", formatError(res));
    return;
  }
  const existing = state.wallets.find((w) => w.walletId === res.data.walletId);
  if (existing) {
    existing.balanceMinor = res.data.balanceMinor;
    renderSessionIndicators();
  }
  showGlobalAlert("pass", `Funded wallet ${res.data.walletId}. New balance: ${formatMinor(res.data.balanceMinor, res.data.currencyCode)}.`);
}

async function handleCheckBalanceByUser(e) {
  e.preventDefault();
  clearGlobalAlert();
  const username = $("bal-username").value.trim() || state.activeUsername;
  const currency = $("bal-currency").value;
  if (!username || !state.activeUserKey) {
    showGlobalAlert("fail", "Username and X-User-API-Key are required.");
    return;
  }

  const path = `/users/${encodeURIComponent(username)}/wallets/${encodeURIComponent(currency)}`;
  const res = await apiRequest("GET", path, {
    headers: { "X-User-API-Key": state.activeUserKey },
  });
  updateOpsInspector("GET", path, res);
  renderBalanceLookupResult(res, username);
}

async function handleCheckBalanceById(e) {
  e.preventDefault();
  clearGlobalAlert();
  const walletId = $("bal-wallet-id").value.trim();
  if (!walletId || !state.activeUserKey) {
    showGlobalAlert("fail", "Wallet UUID and X-User-API-Key are required.");
    return;
  }

  const path = `/wallets/${encodeURIComponent(walletId)}`;
  const res = await apiRequest("GET", path, {
    headers: { "X-User-API-Key": state.activeUserKey },
  });
  updateOpsInspector("GET", path, res);
  renderBalanceLookupResult(res, "");
}

function renderBalanceLookupResult(res, usernameHint) {
  const box = $("balance-lookup-result");
  box.classList.remove("hidden");
  if (!res.ok || !res.data) {
    box.innerHTML = `<span class="badge badge-fail">FAIL</span> ${escapeHtml(formatError(res))}`;
    return;
  }
  upsertWallet(res.data, usernameHint);
  box.innerHTML = `
    <span class="badge badge-pass">OK</span>
    <strong>${escapeHtml(formatMinor(res.data.balanceMinor, res.data.currencyCode))}</strong>
    <div class="mono">walletId: ${escapeHtml(res.data.walletId)}</div>
    <div class="mono">userId: ${escapeHtml(res.data.userId)}</div>
  `;
}

async function handleTransfer(e) {
  e.preventDefault();
  clearGlobalAlert();
  const sourceWalletId = $("tx-src-id").value.trim();
  const destinationWalletId = $("tx-dst-id").value.trim();
  const currencyCode = $("tx-currency").value;
  const amountMinor = Number($("tx-amount").value);
  const idempotencyKey = $("tx-idempotency-key").value;

  if (!state.activeUserKey) {
    showGlobalAlert("fail", "Active X-User-API-Key (for source wallet owner) is required.");
    return;
  }
  if (!Number.isInteger(amountMinor) || amountMinor <= 0) {
    showGlobalAlert("fail", "Transfer amount must be a positive integer in minor units.");
    return;
  }

  const confirmed = await showConfirmModal(
    "Confirm Money Transfer",
    `Source: ${sourceWalletId}\nDestination: ${destinationWalletId}\nAmount: ${formatMinor(amountMinor, currencyCode)}\nIdempotency-Key: ${idempotencyKey}`
  );
  if (!confirmed) return;

  const res = await apiRequest("POST", "/transfers", {
    headers: {
      "X-User-API-Key": state.activeUserKey,
      "Idempotency-Key": idempotencyKey,
    },
    body: { sourceWalletId, destinationWalletId, currencyCode, amountMinor },
  });
  updateOpsInspector("POST", "/transfers", res);

  if (!res.ok || !res.data) {
    showGlobalAlert("fail", formatError(res));
    return;
  }

  const replayed = res.status === 200 && res.headers.idempotentReplayed === "true";
  recordTransfer(res.data, replayed);
  $("lookup-transfer-id").value = res.data.transferId;
  await refreshWalletIfKnown(sourceWalletId);
  await refreshWalletIfKnown(destinationWalletId);
  showGlobalAlert(
    replayed ? "info" : "pass",
    replayed
      ? `Idempotent replay (200 OK, Idempotent-Replayed: true) for transfer ${res.data.transferId}.`
      : `Transfer completed (201 Created): ${res.data.transferId}.`
  );
}

async function refreshWalletIfKnown(walletId) {
  const key = findUserKeyForWallet(walletId);
  if (!key) return;
  const res = await apiRequest("GET", `/wallets/${encodeURIComponent(walletId)}`, {
    headers: { "X-User-API-Key": key },
  });
  if (res.ok && res.data) {
    upsertWallet(res.data);
  }
}

async function handleLookupTransfer(e) {
  e.preventDefault();
  clearGlobalAlert();
  const transferId = $("lookup-transfer-id").value.trim();
  if (!transferId || !state.activeUserKey) {
    showGlobalAlert("fail", "Transfer UUID and X-User-API-Key are required.");
    return;
  }
  const path = `/transfers/${encodeURIComponent(transferId)}`;
  const res = await apiRequest("GET", path, {
    headers: { "X-User-API-Key": state.activeUserKey },
  });
  updateOpsInspector("GET", path, res);

  const box = $("transfer-lookup-result");
  box.classList.remove("hidden");
  if (!res.ok || !res.data) {
    box.innerHTML = `<span class="badge badge-fail">FAIL</span> ${escapeHtml(formatError(res))}`;
    return;
  }
  box.innerHTML = `
    <span class="badge badge-pass">${escapeHtml(res.data.status)}</span>
    <strong>${escapeHtml(formatMinor(res.data.amountMinor, res.data.currencyCode))}</strong>
    <div class="mono">transferId: ${escapeHtml(res.data.transferId)}</div>
    <div class="mono">from: ${escapeHtml(res.data.sourceWalletId)}</div>
    <div class="mono">to: ${escapeHtml(res.data.destinationWalletId)}</div>
    ${res.data.reversalOf ? `<div class="mono">reversalOf: ${escapeHtml(res.data.reversalOf)}</div>` : ""}
  `;
}

async function handleReverseTransfer() {
  clearGlobalAlert();
  const transferId = $("lookup-transfer-id").value.trim();
  if (!transferId || !state.activeUserKey) {
    showGlobalAlert("fail", "Enter Transfer UUID and ensure the original source owner's X-User-API-Key is active.");
    return;
  }

  const confirmed = await showConfirmModal(
    "Confirm Transfer Reversal",
    `Create a full compensating reversal for transfer:\n${transferId}\n\nNote: Original ledger entries are never altered; a new REVERSAL transaction is posted.`
  );
  if (!confirmed) return;

  const path = `/transfers/${encodeURIComponent(transferId)}/reversal`;
  const res = await apiRequest("POST", path, {
    headers: { "X-User-API-Key": state.activeUserKey },
  });
  updateOpsInspector("POST", path, res);

  const box = $("transfer-lookup-result");
  box.classList.remove("hidden");
  if (!res.ok || !res.data) {
    box.innerHTML = `<span class="badge badge-fail">FAIL</span> ${escapeHtml(formatError(res))}`;
    showGlobalAlert("fail", formatError(res));
    return;
  }

  recordTransfer(res.data, false);
  await refreshWalletIfKnown(res.data.sourceWalletId);
  await refreshWalletIfKnown(res.data.destinationWalletId);
  box.innerHTML = `<span class="badge badge-pass">REVERSED</span> Compensating transfer <span class="mono">${escapeHtml(res.data.transferId)}</span> created.`;
  showGlobalAlert("pass", `Transfer ${transferId} reversed via compensating transfer ${res.data.transferId}.`);
}

// ---------------- Concurrency Testing Lab ----------------

async function fetchWalletBalanceSafe(walletId, preferredKey) {
  if (!walletId) return null;
  const key = preferredKey || findUserKeyForWallet(walletId);
  if (!key) return null;
  const res = await apiRequest("GET", `/wallets/${encodeURIComponent(walletId)}`, {
    headers: { "X-User-API-Key": key },
  });
  if (res.ok && res.data) {
    upsertWallet(res.data);
    return res.data;
  }
  return { errorStatus: res.status, error: formatError(res) };
}

function classifyTransferResponse(res) {
  if (res.status === 201) {
    return { label: "ORIGINAL", badge: "badge-pass" };
  }
  if (res.status === 200 && res.headers.idempotentReplayed === "true") {
    return { label: "REPLAYED", badge: "badge-info" };
  }
  if (res.status === 200) {
    return { label: "OK (200)", badge: "badge-info" };
  }
  if (res.data && res.data.error && res.data.error.code === "INSUFFICIENT_FUNDS") {
    return { label: "INSUFFICIENT_FUNDS", badge: "badge-warn" };
  }
  return { label: res.data?.error?.code || `REJECTED (${res.status})`, badge: "badge-fail" };
}

function renderConcurrencyResults({
  modeLabel,
  totalRequests,
  results,
  totalDurationMs,
  preSource,
  postSource,
  preDest,
  postDest,
  currencyCode,
  verdict,
}) {
  const successCount = results.filter((r) => r.res.status === 201).length;
  const replayedCount = results.filter((r) => r.res.status === 200 && r.res.headers.idempotentReplayed === "true").length;
  const rejectedCount = results.filter((r) => !r.res.ok).length;

  $("conc-subtitle").textContent = modeLabel;
  $("kpi-total").textContent = String(totalRequests);
  $("kpi-success").textContent = String(successCount);
  $("kpi-replayed").textContent = String(replayedCount);
  $("kpi-rejected").textContent = String(rejectedCount);
  $("kpi-duration").textContent = `${totalDurationMs} ms`;

  const badge = $("conc-verdict-badge");
  badge.textContent = verdict.status;
  badge.className = `badge ${verdict.status === "PASS" ? "badge-pass" : verdict.status === "FAIL" ? "badge-fail" : "badge-info"}`;

  const detail = $("conc-verdict-detail");
  detail.className = `verdict-detail ${verdict.status === "PASS" ? "pass" : verdict.status === "FAIL" ? "fail" : "info"}`;
  detail.textContent = verdict.message;
  detail.classList.remove("hidden");

  const balBox = $("conc-balance-comparison");
  const lines = [];
  if (preSource && !preSource.error && postSource && !postSource.error) {
    const delta = BigInt(String(postSource.balanceMinor)) - BigInt(String(preSource.balanceMinor));
    lines.push(
      `<div><strong>Source Wallet (${escapeHtml(postSource.walletId)}):</strong> ` +
        `Before: ${escapeHtml(formatMinor(preSource.balanceMinor, currencyCode))} &rarr; ` +
        `After: ${escapeHtml(formatMinor(postSource.balanceMinor, currencyCode))} ` +
        `(Delta: ${delta >= 0n ? "+" : ""}${delta} minor)</div>`
    );
  } else {
    lines.push(`<div class="muted">Source wallet balance snapshot unavailable (${escapeHtml(postSource?.error || preSource?.error || "missing key")}).</div>`);
  }

  if (preDest && !preDest.error && postDest && !postDest.error) {
    const delta = BigInt(String(postDest.balanceMinor)) - BigInt(String(preDest.balanceMinor));
    lines.push(
      `<div><strong>Destination Wallet (${escapeHtml(postDest.walletId)}):</strong> ` +
        `Before: ${escapeHtml(formatMinor(preDest.balanceMinor, currencyCode))} &rarr; ` +
        `After: ${escapeHtml(formatMinor(postDest.balanceMinor, currencyCode))} ` +
        `(Delta: ${delta >= 0n ? "+" : ""}${delta} minor)</div>`
    );
  } else {
    lines.push(
      `<div class="muted">Destination wallet balance not queried (owned by another user or key not in session).</div>`
    );
  }
  balBox.innerHTML = lines.join("");
  balBox.classList.remove("hidden");

  const tbody = $("conc-results-tbody");
  tbody.innerHTML = results
    .map((item, idx) => {
      const cls = classifyTransferResponse(item.res);
      const txOrErr = item.res.ok && item.res.data
        ? item.res.data.transferId
        : (item.res.data?.error?.code || `HTTP ${item.res.status}`);
      const detailMsg = item.res.ok && item.res.data
        ? `status=${item.res.data.status}, amountMinor=${item.res.data.amountMinor}`
        : (item.res.data?.error?.message || item.res.rawText || "Error");
      return `<tr>
        <td>${idx + 1}</td>
        <td class="mono">${escapeHtml(item.idempotencyKey)}</td>
        <td>${escapeHtml(item.amountMinor)}</td>
        <td><strong>${item.res.status}</strong></td>
        <td><span class="badge ${cls.badge}">${escapeHtml(cls.label)}</span></td>
        <td class="mono">${escapeHtml(item.res.headers.idempotentReplayed || "-")}</td>
        <td class="mono">${escapeHtml(txOrErr)}</td>
        <td>${item.res.durationMs}</td>
        <td>${escapeHtml(detailMsg)}</td>
      </tr>`;
    })
    .join("");
}

async function runSameKeyConcurrency(e) {
  e.preventDefault();
  clearGlobalAlert();
  const sourceWalletId = $("c1-src-id").value.trim();
  const destinationWalletId = $("c1-dst-id").value.trim();
  const currencyCode = $("c1-currency").value;
  const amountMinor = Number($("c1-amount").value);
  const count = Number($("c1-count").value);
  const idempotencyKey = $("c1-key").value;

  const userKey = findUserKeyForWallet(sourceWalletId);
  if (!userKey) {
    showGlobalAlert("fail", "Source owner's X-User-API-Key is required in Session Keys.");
    return;
  }
  if (!Number.isInteger(count) || count < 2 || count > 50) {
    showGlobalAlert("fail", "Simultaneous request count must be between 2 and 50.");
    return;
  }

  const confirmed = await showConfirmModal(
    "Run Same-Idempotency-Key Concurrency Test",
    `Fire ${count} simultaneous POST /transfers requests using Promise.all\n` +
      `Source: ${sourceWalletId}\nDestination: ${destinationWalletId}\n` +
      `Amount: ${formatMinor(amountMinor, currencyCode)}\nShared Idempotency-Key: ${idempotencyKey}`
  );
  if (!confirmed) return;

  $("conc-loading").classList.remove("hidden");
  $("btn-run-c1").disabled = true;
  $("btn-run-c2").disabled = true;

  try {
    const preSource = await fetchWalletBalanceSafe(sourceWalletId, userKey);
    const destKey = state.users.find((u) => {
      const w = state.wallets.find((x) => x.walletId === destinationWalletId);
      return w && w.userId === u.userId;
    })?.apiKey;
    const preDest = destKey ? await fetchWalletBalanceSafe(destinationWalletId, destKey) : null;

    const batchStart = performance.now();
    const promises = Array.from({ length: count }, () =>
      apiRequest("POST", "/transfers", {
        headers: {
          "X-User-API-Key": userKey,
          "Idempotency-Key": idempotencyKey,
        },
        body: { sourceWalletId, destinationWalletId, currencyCode, amountMinor },
      }).then((res) => ({ idempotencyKey, amountMinor, res }))
    );
    const results = await Promise.all(promises);
    const totalDurationMs = Math.round((performance.now() - batchStart) * 100) / 100;

    const postSource = await fetchWalletBalanceSafe(sourceWalletId, userKey);
    const postDest = destKey ? await fetchWalletBalanceSafe(destinationWalletId, destKey) : null;

    const created = results.filter((r) => r.res.status === 201);
    const replayed = results.filter((r) => r.res.status === 200 && r.res.headers.idempotentReplayed === "true");
    const transferIds = new Set(results.filter((r) => r.res.ok && r.res.data?.transferId).map((r) => r.res.data.transferId));

    created.forEach((r) => recordTransfer(r.res.data, false));

    let verdict;
    if (created.length === 1 && replayed.length === count - 1 && transferIds.size === 1) {
      const singleDebitOk =
        preSource && !preSource.error && postSource && !postSource.error
          ? BigInt(String(preSource.balanceMinor)) - BigInt(String(postSource.balanceMinor)) === BigInt(amountMinor)
          : true;
      verdict = singleDebitOk
        ? {
            status: "PASS",
            message: `Exactly 1 original transfer (201 Created) and ${replayed.length} idempotent replays (200 OK, Idempotent-Replayed: true), all returning transferId ${[...transferIds][0]}, with source debited once.`,
          }
        : {
            status: "FAIL",
            message: `Responses matched 1 original + ${replayed.length} replays, but wallet balance delta did not equal ${amountMinor} minor units.`,
          };
    } else {
      verdict = {
        status: "FAIL",
        message: `Expected 1x 201 Created and ${count - 1}x 200 Idempotent-Replayed, but observed ${created.length}x 201, ${replayed.length}x 200 replay, and ${results.length - created.length - replayed.length} other responses. See table for exact backend errors.`,
      };
    }

    renderConcurrencyResults({
      modeLabel: `Same Idempotency-Key (${idempotencyKey}) — ${count} simultaneous requests`,
      totalRequests: count,
      results,
      totalDurationMs,
      preSource,
      postSource,
      preDest,
      postDest,
      currencyCode,
      verdict,
    });
  } finally {
    $("conc-loading").classList.add("hidden");
    $("btn-run-c1").disabled = false;
    $("btn-run-c2").disabled = false;
  }
}

async function runOverdraftConcurrency(e) {
  e.preventDefault();
  clearGlobalAlert();
  const sourceWalletId = $("c2-src-id").value.trim();
  const destinationWalletId = $("c2-dst-id").value.trim();
  const currencyCode = $("c2-currency").value;
  const count = Number($("c2-count").value);
  const mode = $("c2-amount-mode").value;
  const prefix = $("c2-prefix").value.trim();

  const userKey = findUserKeyForWallet(sourceWalletId);
  if (!userKey) {
    showGlobalAlert("fail", "Source owner's X-User-API-Key is required in Session Keys.");
    return;
  }
  if (!Number.isInteger(count) || count < 2 || count > 50) {
    showGlobalAlert("fail", "Simultaneous request count must be between 2 and 50.");
    return;
  }

  let amounts = [];
  if (mode === "uniform") {
    const amt = Number($("c2-amount").value);
    if (!Number.isInteger(amt) || amt <= 0) {
      showGlobalAlert("fail", "Amount must be a positive integer.");
      return;
    }
    amounts = Array.from({ length: count }, () => amt);
  } else {
    const parsed = $("c2-custom-amounts")
      .value.split(",")
      .map((s) => Number(s.trim()))
      .filter((n) => Number.isInteger(n) && n > 0);
    if (parsed.length !== count) {
      showGlobalAlert("fail", `Enter exactly ${count} comma-separated positive integer amounts.`);
      return;
    }
    amounts = parsed;
  }

  const confirmed = await showConfirmModal(
    "Run Overdraft / Distinct-Keys Concurrency Test",
    `Fire ${count} simultaneous POST /transfers requests with distinct Idempotency-Key values\n` +
      `Source: ${sourceWalletId}\nDestination: ${destinationWalletId}\n` +
      `Amounts (minor): ${amounts.join(", ")}`
  );
  if (!confirmed) return;

  $("conc-loading").classList.remove("hidden");
  $("btn-run-c1").disabled = true;
  $("btn-run-c2").disabled = true;

  try {
    const preSource = await fetchWalletBalanceSafe(sourceWalletId, userKey);
    const destKey = state.users.find((u) => {
      const w = state.wallets.find((x) => x.walletId === destinationWalletId);
      return w && w.userId === u.userId;
    })?.apiKey;
    const preDest = destKey ? await fetchWalletBalanceSafe(destinationWalletId, destKey) : null;

    const batchStart = performance.now();
    const promises = amounts.map((amt, i) => {
      const key = `${prefix}-${i + 1}`;
      return apiRequest("POST", "/transfers", {
        headers: {
          "X-User-API-Key": userKey,
          "Idempotency-Key": key,
        },
        body: { sourceWalletId, destinationWalletId, currencyCode, amountMinor: amt },
      }).then((res) => ({ idempotencyKey: key, amountMinor: amt, res }));
    });
    const results = await Promise.all(promises);
    const totalDurationMs = Math.round((performance.now() - batchStart) * 100) / 100;

    const postSource = await fetchWalletBalanceSafe(sourceWalletId, userKey);
    const postDest = destKey ? await fetchWalletBalanceSafe(destinationWalletId, destKey) : null;

    const succeeded = results.filter((r) => r.res.status === 201);
    const insufficient = results.filter((r) => r.res.data?.error?.code === "INSUFFICIENT_FUNDS");
    const otherRejected = results.filter((r) => !r.res.ok && r.res.data?.error?.code !== "INSUFFICIENT_FUNDS");

    succeeded.forEach((r) => recordTransfer(r.res.data, false));

    const totalSucceededMinor = succeeded.reduce((acc, r) => acc + BigInt(r.amountMinor), 0n);
    let verdict;
    if (preSource && !preSource.error && postSource && !postSource.error) {
      const preBal = BigInt(String(preSource.balanceMinor));
      const postBal = BigInt(String(postSource.balanceMinor));
      const noOverdraft = postBal >= 0n;
      const exactAccounting = preBal - postBal === totalSucceededMinor;
      if (noOverdraft && exactAccounting && otherRejected.length === 0) {
        verdict = {
          status: "PASS",
          message: `${succeeded.length} transfer(s) succeeded totaling ${totalSucceededMinor} minor units; ${insufficient.length} rejected with 409 INSUFFICIENT_FUNDS. Final source balance (${postBal}) matches pre-balance minus debits with zero overdraft.`,
        };
      } else if (!noOverdraft || !exactAccounting) {
        verdict = {
          status: "FAIL",
          message: `Balance invariant check failed: pre=${preBal}, post=${postBal}, succeededSum=${totalSucceededMinor}.`,
        };
      } else {
        verdict = {
          status: "INFO",
          message: `${succeeded.length} succeeded, ${insufficient.length} INSUFFICIENT_FUNDS, ${otherRejected.length} other rejections (e.g. rate limit or busy). Final balance (${postBal}) remains consistent.`,
        };
      }
    } else {
      verdict = {
        status: "INFO",
        message: `Completed ${results.length} requests (${succeeded.length} succeeded, ${insufficient.length} INSUFFICIENT_FUNDS).`,
      };
    }

    renderConcurrencyResults({
      modeLabel: `Different Idempotency Keys / Overdraft Race (${prefix}-1..${count})`,
      totalRequests: count,
      results,
      totalDurationMs,
      preSource,
      postSource,
      preDest,
      postDest,
      currencyCode,
      verdict,
    });
  } finally {
    $("conc-loading").classList.add("hidden");
    $("btn-run-c1").disabled = false;
    $("btn-run-c2").disabled = false;
  }
}

// ---------------- Ledger & Verification ----------------

async function fetchLedgerEntriesPage(walletId, cursor, limit) {
  clearGlobalAlert();
  const userKey = findUserKeyForWallet(walletId);
  if (!userKey) {
    showGlobalAlert("fail", "X-User-API-Key (for wallet owner) is required to view ledger entries.");
    return;
  }
  const path = `/wallets/${encodeURIComponent(walletId)}/ledger-entries?cursor=${encodeURIComponent(cursor)}&limit=${encodeURIComponent(limit)}`;
  const res = await apiRequest("GET", path, {
    headers: { "X-User-API-Key": userKey },
  });

  const tbody = $("ledger-entries-tbody");
  const info = $("ledger-page-info");
  const nextBtn = $("btn-ledger-next-page");

  if (!res.ok || !res.data) {
    info.textContent = formatError(res);
    tbody.innerHTML = `<tr><td colspan="7" class="muted center">${escapeHtml(formatError(res))}</td></tr>`;
    nextBtn.classList.add("hidden");
    showGlobalAlert("fail", formatError(res));
    return;
  }

  const entries = res.data.entries || [];
  state.ledgerLastWalletId = walletId;
  state.ledgerNextCursor = res.data.nextCursor;
  state.ledgerLimit = limit;

  info.textContent = `Showing ${entries.length} entries for ${walletId} (cursor > ${cursor}). nextCursor: ${res.data.nextCursor ?? "null (end)"}`;
  if (res.data.nextCursor !== null && res.data.nextCursor !== undefined) {
    nextBtn.textContent = `Next Page (cursor=${res.data.nextCursor})`;
    nextBtn.classList.remove("hidden");
  } else {
    nextBtn.classList.add("hidden");
  }

  if (entries.length === 0) {
    tbody.innerHTML = `<tr><td colspan="7" class="muted center">No ledger entries found after cursor ${escapeHtml(cursor)}.</td></tr>`;
    return;
  }

  tbody.innerHTML = entries
    .map(
      (e) => `<tr>
        <td>${e.sequenceNo}</td>
        <td class="mono">${escapeHtml(e.entryId)}</td>
        <td class="mono">${escapeHtml(e.transactionId)}</td>
        <td>${escapeHtml(e.currencyCode)}</td>
        <td>${e.debitMinor > 0 ? escapeHtml(formatMinor(e.debitMinor, e.currencyCode)) : "0"}</td>
        <td>${e.creditMinor > 0 ? escapeHtml(formatMinor(e.creditMinor, e.currencyCode)) : "0"}</td>
        <td>${escapeHtml(e.createdAt)}</td>
      </tr>`
    )
    .join("");
}

async function handleVerifyIntegrity() {
  clearGlobalAlert();
  if (!state.adminKey) {
    showGlobalAlert("fail", "X-Admin-API-Key is required in Session Keys to run ledger integrity verification.");
    return;
  }
  const res = await apiRequest("GET", "/admin/ledger-integrity", {
    headers: { "X-Admin-API-Key": state.adminKey },
  });
  const badge = $("integrity-badge");
  const summary = $("integrity-summary");
  const raw = $("integrity-raw");
  raw.classList.remove("hidden");
  raw.textContent = res.data ? JSON.stringify(res.data, null, 2) : "(empty)";

  if (!res.ok || !res.data) {
    badge.textContent = `FAIL (${res.status})`;
    badge.className = "badge badge-fail";
    summary.innerHTML = `<p class="alert alert-fail">${escapeHtml(formatError(res))}</p>`;
    return;
  }

  const r = res.data;
  badge.textContent = r.status;
  badge.className = `badge ${r.status === "PASS" ? "badge-pass" : "badge-fail"}`;
  summary.innerHTML = `
    <dl>
      <dt>Status</dt><dd><strong>${escapeHtml(r.status)}</strong></dd>
      <dt>Total Entries</dt><dd>${r.totalEntries}</dd>
      <dt>Last Sequence</dt><dd>${r.lastSequence}</dd>
      <dt>Hash Chain Valid</dt><dd>${r.chainValid}</dd>
      <dt>HMAC Checkpoint Valid</dt><dd>${r.checkpointValid}</dd>
      <dt>Earliest Mismatch</dt><dd>${r.earliestMismatchSequence ?? "None"}</dd>
      <dt>Details</dt><dd>${escapeHtml(r.details)}</dd>
    </dl>
  `;
}

async function handleRunReconciliation() {
  clearGlobalAlert();
  if (!state.adminKey) {
    showGlobalAlert("fail", "X-Admin-API-Key is required in Session Keys to run reconciliation.");
    return;
  }
  const res = await apiRequest("GET", "/admin/reconciliation", {
    headers: { "X-Admin-API-Key": state.adminKey },
  });
  const badge = $("reconciliation-badge");
  const summary = $("reconciliation-summary");
  const raw = $("reconciliation-raw");
  raw.classList.remove("hidden");
  raw.textContent = res.data ? JSON.stringify(res.data, null, 2) : "(empty)";

  if (!res.ok || !res.data) {
    badge.textContent = `FAIL (${res.status})`;
    badge.className = "badge badge-fail";
    summary.innerHTML = `<p class="alert alert-fail">${escapeHtml(formatError(res))}</p>`;
    return;
  }

  const r = res.data;
  badge.textContent = r.status;
  badge.className = `badge ${r.status === "PASS" ? "badge-pass" : "badge-fail"}`;
  const totalsRows = (r.currencyTotals || [])
    .map(
      (ct) =>
        `<tr><td>${escapeHtml(ct.currencyCode)}</td><td>${escapeHtml(ct.totalDebitsMinor)}</td><td>${escapeHtml(ct.totalCreditsMinor)}</td><td>${ct.balanced ? "PASS" : "FAIL"}</td></tr>`
    )
    .join("");

  summary.innerHTML = `
    <dl>
      <dt>Status</dt><dd><strong>${escapeHtml(r.status)}</strong></dd>
      <dt>Wallets Matched</dt><dd>${r.matchedWalletCount} / ${r.walletCount}</dd>
      <dt>Unbalanced Transactions</dt><dd>${(r.unbalancedTransactions || []).length}</dd>
      <dt>Wallet Discrepancies</dt><dd>${(r.walletDiscrepancies || []).length}</dd>
      <dt>Checked At</dt><dd>${escapeHtml(r.checkedAt)}</dd>
    </dl>
    <div class="table-wrap" style="margin-top:8px;">
      <table>
        <thead><tr><th>Currency</th><th>Total Debits</th><th>Total Credits</th><th>Balanced</th></tr></thead>
        <tbody>${totalsRows || '<tr><td colspan="4" class="muted">No entries</td></tr>'}</tbody>
      </table>
    </div>
  `;
}

// ---------------- Event Wiring ----------------

function bindWalletSelectToInput(selectId, inputId) {
  $(selectId).addEventListener("change", () => {
    const val = $(selectId).value;
    if (val) {
      $(inputId).value = val;
    }
  });
}

function bindAmountPreview(amountId, currencyId, previewId) {
  function update() {
    const val = $(amountId).value;
    const cur = $(currencyId).value;
    $(previewId).textContent = val ? `= ${formatMinor(val, cur)}` : "";
  }
  $(amountId).addEventListener("input", update);
  $(currencyId).addEventListener("change", update);
  update();
}

function init() {
  // Navigation
  document.querySelectorAll(".nav-btn").forEach((btn) => {
    btn.addEventListener("click", () => switchSection(btn.dataset.section));
  });
  document.querySelectorAll("[data-goto]").forEach((btn) => {
    btn.addEventListener("click", () => switchSection(btn.dataset.goto));
  });

  // Visibility toggles
  document.querySelectorAll(".btn-toggle-vis").forEach((btn) => {
    btn.addEventListener("click", () => {
      const input = $(btn.dataset.target);
      if (input.type === "password") {
        input.type = "text";
        btn.textContent = "Hide";
      } else {
        input.type = "password";
        btn.textContent = "Show";
      }
    });
  });

  // Session credential inputs
  $("active-username").addEventListener("input", (e) => {
    state.activeUsername = e.target.value.trim();
    renderSessionIndicators();
  });
  $("active-user-key").addEventListener("input", (e) => {
    state.activeUserKey = e.target.value.trim();
  });
  $("admin-api-key").addEventListener("input", (e) => {
    state.adminKey = e.target.value.trim();
    renderSessionIndicators();
  });
  $("session-user-select").addEventListener("change", (e) => {
    const user = state.users.find((u) => u.userId === e.target.value);
    if (user) {
      state.activeUsername = user.username;
      state.activeUserKey = user.apiKey;
      syncSessionInputsFromState();
    }
  });
  $("btn-clear-session").addEventListener("click", () => {
    state.users = [];
    state.wallets = [];
    state.transfers = [];
    state.activeUsername = "";
    state.activeUserKey = "";
    state.adminKey = "";
    syncSessionInputsFromState();
    renderRecentTransfers();
    showGlobalAlert("info", "Cleared all in-memory session credentials and cached wallets.");
  });

  // Topbar / Dashboard
  $("btn-check-health").addEventListener("click", checkHealth);
  $("btn-refresh-dashboard").addEventListener("click", refreshDashboardWallets);
  $("btn-dash-load-ledger").addEventListener("click", fetchDashboardLedgerSummary);

  // Operations
  $("form-register-user").addEventListener("submit", handleRegisterUser);
  $("form-create-wallet").addEventListener("submit", handleCreateWallet);
  $("form-fund-wallet").addEventListener("submit", handleFundWallet);
  $("form-check-balance-user").addEventListener("submit", handleCheckBalanceByUser);
  $("form-check-balance-id").addEventListener("submit", handleCheckBalanceById);
  $("form-transfer").addEventListener("submit", handleTransfer);
  $("form-transfer-lookup").addEventListener("submit", handleLookupTransfer);
  $("btn-reverse-transfer").addEventListener("click", handleReverseTransfer);

  $("btn-gen-tx-key").addEventListener("click", () => {
    $("tx-idempotency-key").value = randomKey("tx");
  });

  bindWalletSelectToInput("fund-wallet-select", "fund-wallet-id");
  bindWalletSelectToInput("tx-src-select", "tx-src-id");
  bindWalletSelectToInput("tx-dst-select", "tx-dst-id");
  bindWalletSelectToInput("c1-src-select", "c1-src-id");
  bindWalletSelectToInput("c1-dst-select", "c1-dst-id");
  bindWalletSelectToInput("c2-src-select", "c2-src-id");
  bindWalletSelectToInput("c2-dst-select", "c2-dst-id");
  bindWalletSelectToInput("ledger-wallet-select", "ledger-wallet-id");

  bindAmountPreview("fund-amount", "fund-currency", "fund-amount-preview");
  bindAmountPreview("tx-amount", "tx-currency", "tx-amount-preview");

  // Concurrency Lab
  $("tx-idempotency-key").value = randomKey("tx");
  $("c1-key").value = randomKey("race-same");
  $("c2-prefix").value = randomKey("race-ovd");

  $("btn-gen-c1-key").addEventListener("click", () => {
    $("c1-key").value = randomKey("race-same");
  });
  $("btn-gen-c2-prefix").addEventListener("click", () => {
    $("c2-prefix").value = randomKey("race-ovd");
  });
  $("c2-amount-mode").addEventListener("change", (e) => {
    const custom = e.target.value === "custom";
    $("c2-uniform-group").classList.toggle("hidden", custom);
    $("c2-custom-group").classList.toggle("hidden", !custom);
  });

  $("form-conc-same-key").addEventListener("submit", runSameKeyConcurrency);
  $("form-conc-overdraft").addEventListener("submit", runOverdraftConcurrency);

  // Ledger & Verification
  $("form-ledger-history").addEventListener("submit", (e) => {
    e.preventDefault();
    const walletId = $("ledger-wallet-id").value.trim();
    const cursor = Number($("ledger-cursor").value || 0);
    const limit = Number($("ledger-limit").value || 20);
    fetchLedgerEntriesPage(walletId, cursor, limit);
  });
  $("btn-ledger-next-page").addEventListener("click", () => {
    if (state.ledgerLastWalletId && state.ledgerNextCursor !== null) {
      $("ledger-cursor").value = String(state.ledgerNextCursor);
      fetchLedgerEntriesPage(state.ledgerLastWalletId, state.ledgerNextCursor, state.ledgerLimit);
    }
  });
  $("btn-verify-integrity").addEventListener("click", handleVerifyIntegrity);
  $("btn-run-reconciliation").addEventListener("click", handleRunReconciliation);

  renderSessionIndicators();
  renderRecentTransfers();
  checkHealth();
}

document.addEventListener("DOMContentLoaded", init);
