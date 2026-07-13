// AccessGuard RAG demo frontend - plain JS, no build step, no framework.
// Talks directly to identity-service, ingestion-service, retrieval-service,
// and audit-service. See config.js for base URLs.

const state = {
  tenants: [],            // [{id, name}]
  principalsByTenant: {}, // tenantId -> [{id, tenantId, type, externalId, displayName}]
  documentsByTenant: {},  // tenantId -> [{id, tenantId, ownerPrincipalId, title, status, ...}]
  actingAs: null,         // {tenantId, tenantName, principalId, displayName, token}
  selectedDocumentId: null,
};

// --- tiny fetch helpers ---

async function toError(res) {
  let detail = "";
  try { detail = await res.text(); } catch (e) { /* ignore */ }
  return new Error(`HTTP ${res.status} ${res.statusText}` + (detail ? `\n${detail}` : ""));
}

async function apiGet(url, token) {
  const headers = token ? { Authorization: `Bearer ${token}` } : {};
  const res = await fetch(url, { headers });
  if (!res.ok) throw await toError(res);
  return res.json();
}

async function apiSend(method, url, body, token) {
  const headers = { "Content-Type": "application/json" };
  if (token) headers.Authorization = `Bearer ${token}`;
  const res = await fetch(url, {
    method,
    headers,
    body: body !== undefined ? JSON.stringify(body) : undefined,
  });
  if (!res.ok) throw await toError(res);
  const text = await res.text();
  return text ? JSON.parse(text) : null;
}

function fmtTime(iso) {
  if (!iso) return "—";
  return new Date(iso).toLocaleString();
}

function principalName(tenantId, principalId) {
  const list = state.principalsByTenant[tenantId] || [];
  const found = list.find((p) => p.id === principalId);
  return found ? found.displayName : principalId;
}

function documentTitle(tenantId, documentId) {
  const list = state.documentsByTenant[tenantId] || [];
  const found = list.find((d) => d.id === documentId);
  return found ? found.title : documentId;
}

// --- tabs ---

document.querySelectorAll(".tab-btn").forEach((btn) => {
  btn.addEventListener("click", () => {
    document.querySelectorAll(".tab-btn").forEach((b) => b.classList.remove("active"));
    document.querySelectorAll(".tab-panel").forEach((p) => p.classList.remove("active"));
    btn.classList.add("active");
    document.getElementById(`tab-${btn.dataset.tab}`).classList.add("active");
    if (btn.dataset.tab === "documents") loadDocuments();
    if (btn.dataset.tab === "audit") { loadMyQueries(); populateHistoryDocumentSelect(); }
  });
});

// --- identity switcher ---

const userSelect = document.getElementById("userSelect");
const statusDot = document.getElementById("statusDot");

userSelect.addEventListener("change", () => {
  const [tenantId, principalId] = userSelect.value.split("::");
  switchActingAs(tenantId, principalId);
});

async function loadTenantsAndPrincipals() {
  state.tenants = await apiGet(`${CONFIG.identityBaseUrl}/api/tenants`);
  userSelect.innerHTML = "";
  for (const tenant of state.tenants) {
    const principals = await apiGet(`${CONFIG.identityBaseUrl}/api/tenants/${tenant.id}/principals`);
    state.principalsByTenant[tenant.id] = principals;
    for (const p of principals) {
      if (p.type !== "USER") continue;
      const opt = document.createElement("option");
      opt.value = `${tenant.id}::${p.id}`;
      opt.textContent = `${p.displayName} — ${tenant.name}`;
      userSelect.appendChild(opt);
    }
  }
  if (userSelect.options.length > 0) {
    userSelect.selectedIndex = 0;
    const [tenantId, principalId] = userSelect.value.split("::");
    await switchActingAs(tenantId, principalId);
  }
}

async function switchActingAs(tenantId, principalId) {
  statusDot.classList.remove("connected");
  const tenant = state.tenants.find((t) => t.id === tenantId);
  const principal = (state.principalsByTenant[tenantId] || []).find((p) => p.id === principalId);
  try {
    const issued = await apiSend(
      "POST",
      `${CONFIG.identityBaseUrl}/api/tenants/${tenantId}/principals/${principalId}/token`,
      undefined
    );
    state.actingAs = {
      tenantId,
      tenantName: tenant ? tenant.name : tenantId,
      principalId,
      displayName: principal ? principal.displayName : principalId,
      token: issued.token,
    };
    statusDot.classList.add("connected");
    statusDot.title = `Token issued, expires ${fmtTime(issued.expiresAt)}`;
  } catch (err) {
    statusDot.title = `Failed to issue token: ${err.message}`;
    state.actingAs = null;
  }

  document.getElementById("askActingAs").textContent = state.actingAs
    ? `Asking as: ${state.actingAs.displayName} (${state.actingAs.tenantName})`
    : "Asking as: — (token issuance failed)";

  state.selectedDocumentId = null;
  document.getElementById("documentDetail").classList.add("hidden");
  document.getElementById("documentDetailEmpty").classList.remove("hidden");

  if (document.getElementById("tab-documents").classList.contains("active")) loadDocuments();
  if (document.getElementById("tab-audit").classList.contains("active")) {
    loadMyQueries();
    populateHistoryDocumentSelect();
  }
}

// --- Ask tab ---

const askForm = document.getElementById("askForm");
const askButton = document.getElementById("askButton");
const askError = document.getElementById("askError");
const askResult = document.getElementById("askResult");

askForm.addEventListener("submit", async (e) => {
  e.preventDefault();
  if (!state.actingAs) {
    showAskError(new Error("No active user/token - pick someone in \"Acting as\" first."));
    return;
  }
  const question = document.getElementById("questionInput").value.trim();
  if (!question) return;

  askButton.disabled = true;
  askButton.textContent = "Asking…";
  askError.classList.add("hidden");
  askResult.classList.add("hidden");

  try {
    const result = await apiSend(
      "POST",
      `${CONFIG.retrievalBaseUrl}/api/query`,
      { question },
      state.actingAs.token
    );
    document.getElementById("answerText").textContent = result.answer;
    const list = document.getElementById("citationsList");
    list.innerHTML = "";
    if (result.citations.length === 0) {
      const li = document.createElement("li");
      li.textContent = "No citations - nothing accessible to this principal matched the question.";
      list.appendChild(li);
    }
    for (const c of result.citations) {
      const li = document.createElement("li");
      li.innerHTML = `<span class="citation-index">${c.index}</span><strong>${c.title}</strong> — chunk ${c.chunkIndex}`;
      list.appendChild(li);
    }
    askResult.classList.remove("hidden");
  } catch (err) {
    showAskError(err);
  } finally {
    askButton.disabled = false;
    askButton.textContent = "Ask";
  }
});

function showAskError(err) {
  askError.textContent = err.message;
  askError.classList.remove("hidden");
}

// --- Documents & Permissions tab ---

document.getElementById("refreshDocumentsBtn").addEventListener("click", loadDocuments);

async function loadDocuments() {
  if (!state.actingAs) return;
  const tenantId = state.actingAs.tenantId;
  const docs = await apiGet(`${CONFIG.ingestionBaseUrl}/api/tenants/${tenantId}/documents`);
  state.documentsByTenant[tenantId] = docs;
  renderDocumentList(docs);
}

function renderDocumentList(docs) {
  const listEl = document.getElementById("documentList");
  listEl.innerHTML = "";
  const sorted = [...docs].sort((a, b) => a.title.localeCompare(b.title));
  for (const doc of sorted) {
    const li = document.createElement("li");
    li.className = doc.id === state.selectedDocumentId ? "selected" : "";
    li.innerHTML = `${doc.title}<span class="doc-status">${doc.status}</span>`;
    li.addEventListener("click", () => selectDocument(doc.id));
    listEl.appendChild(li);
  }
}

async function selectDocument(documentId) {
  state.selectedDocumentId = documentId;
  const tenantId = state.actingAs.tenantId;
  renderDocumentList(state.documentsByTenant[tenantId] || []);

  const doc = (state.documentsByTenant[tenantId] || []).find((d) => d.id === documentId);
  document.getElementById("documentDetailEmpty").classList.add("hidden");
  document.getElementById("documentDetail").classList.remove("hidden");
  document.getElementById("documentTitle").textContent = doc.title;
  document.getElementById("documentStatus").textContent = doc.status;
  document.getElementById("documentOwner").textContent =
    `Owner: ${principalName(tenantId, doc.ownerPrincipalId)}`;
  document.getElementById("documentActionError").classList.add("hidden");

  await loadPermissions(tenantId, documentId);
  populateGrantPrincipalSelect(tenantId);
}

async function loadPermissions(tenantId, documentId) {
  const permissions = await apiGet(
    `${CONFIG.identityBaseUrl}/api/tenants/${tenantId}/documents/${documentId}/permissions`
  );
  const tbody = document.getElementById("permissionsTableBody");
  tbody.innerHTML = "";
  for (const perm of permissions) {
    const tr = document.createElement("tr");
    const badgeClass = perm.accessLevel === "READ" ? "read" : "deny";
    tr.innerHTML = `
      <td>${principalName(tenantId, perm.principalId)}</td>
      <td><span class="access-badge ${badgeClass}">${perm.accessLevel}</span></td>
      <td>${fmtTime(perm.grantedAt)}</td>
      <td><button class="revoke-btn">Revoke</button></td>
    `;
    tr.querySelector(".revoke-btn").addEventListener("click", () =>
      revokePermission(tenantId, documentId, perm.principalId)
    );
    tbody.appendChild(tr);
  }
}

function populateGrantPrincipalSelect(tenantId) {
  const select = document.getElementById("grantPrincipalSelect");
  select.innerHTML = "";
  for (const p of state.principalsByTenant[tenantId] || []) {
    const opt = document.createElement("option");
    opt.value = p.id;
    opt.textContent = `${p.displayName}${p.type === "GROUP" ? " (group)" : ""}`;
    select.appendChild(opt);
  }
}

document.getElementById("grantButton").addEventListener("click", async () => {
  const tenantId = state.actingAs.tenantId;
  const documentId = state.selectedDocumentId;
  const principalId = document.getElementById("grantPrincipalSelect").value;
  const accessLevel = document.getElementById("grantAccessLevelSelect").value;
  const errorEl = document.getElementById("documentActionError");
  errorEl.classList.add("hidden");
  try {
    await apiSend(
      "PUT",
      `${CONFIG.identityBaseUrl}/api/tenants/${tenantId}/documents/${documentId}/permissions/${principalId}`,
      { accessLevel }
    );
    await loadPermissions(tenantId, documentId);
  } catch (err) {
    errorEl.textContent = err.message;
    errorEl.classList.remove("hidden");
  }
});

async function revokePermission(tenantId, documentId, principalId) {
  const errorEl = document.getElementById("documentActionError");
  errorEl.classList.add("hidden");
  try {
    await apiSend(
      "DELETE",
      `${CONFIG.identityBaseUrl}/api/tenants/${tenantId}/documents/${documentId}/permissions/${principalId}`,
      undefined
    );
    await loadPermissions(tenantId, documentId);
  } catch (err) {
    errorEl.textContent = err.message;
    errorEl.classList.remove("hidden");
  }
}

// --- Audit tab ---

document.getElementById("refreshMyQueriesBtn").addEventListener("click", loadMyQueries);

async function loadMyQueries() {
  if (!state.actingAs) return;
  const { tenantId, principalId, displayName, tenantName } = state.actingAs;
  document.getElementById("myQueriesActingAs").textContent = `${displayName} — ${tenantName}`;

  const page = await apiGet(
    `${CONFIG.auditBaseUrl}/api/tenants/${tenantId}/audit/queries?principalId=${principalId}&size=20`
  );
  const tbody = document.getElementById("myQueriesTableBody");
  tbody.innerHTML = "";
  for (const entry of page.content) {
    const payload = entry.payload;
    const docs = (payload.retrievedDocumentIds || [])
      .map((id) => documentTitle(tenantId, id))
      .join(", ") || "—";
    const tr = document.createElement("tr");
    tr.innerHTML = `
      <td>${payload.question}</td>
      <td>${docs}</td>
      <td>${payload.answered ? "yes" : "no"}</td>
      <td>${fmtTime(entry.createdAt)}</td>
    `;
    tbody.appendChild(tr);
  }
}

function populateHistoryDocumentSelect() {
  if (!state.actingAs) return;
  const tenantId = state.actingAs.tenantId;
  const select = document.getElementById("historyDocumentSelect");
  const docs = state.documentsByTenant[tenantId];
  const render = (list) => {
    select.innerHTML = "";
    for (const doc of [...list].sort((a, b) => a.title.localeCompare(b.title))) {
      const opt = document.createElement("option");
      opt.value = doc.id;
      opt.textContent = doc.title;
      select.appendChild(opt);
    }
    if (select.options.length > 0) loadDocumentHistory(select.value);
  };
  if (docs) {
    render(docs);
  } else {
    apiGet(`${CONFIG.ingestionBaseUrl}/api/tenants/${tenantId}/documents`).then((list) => {
      state.documentsByTenant[tenantId] = list;
      render(list);
    });
  }
}

document.getElementById("historyDocumentSelect").addEventListener("change", (e) => {
  loadDocumentHistory(e.target.value);
});

async function loadDocumentHistory(documentId) {
  if (!state.actingAs || !documentId) return;
  const tenantId = state.actingAs.tenantId;
  const page = await apiGet(
    `${CONFIG.auditBaseUrl}/api/tenants/${tenantId}/audit/permission-changes?documentId=${documentId}&size=20`
  );
  const tbody = document.getElementById("documentHistoryTableBody");
  tbody.innerHTML = "";
  for (const entry of page.content) {
    const tr = document.createElement("tr");
    if (entry.eventType === "DRIFT_DETECTED") {
      tr.innerHTML = `
        <td>—</td>
        <td>ACL drift detected &amp; corrected</td>
        <td>—</td>
        <td>${fmtTime(entry.createdAt)}</td>
      `;
    } else {
      const payload = entry.payload;
      const badgeClass = payload.accessLevel === "READ" ? "read" : "deny";
      tr.innerHTML = `
        <td>${principalName(tenantId, entry.principalId)}</td>
        <td>${payload.changeType}</td>
        <td>${payload.accessLevel ? `<span class="access-badge ${badgeClass}">${payload.accessLevel}</span>` : "—"}</td>
        <td>${fmtTime(entry.createdAt)}</td>
      `;
    }
    tbody.appendChild(tr);
  }
}

// --- boot ---

loadTenantsAndPrincipals().catch((err) => {
  statusDot.title = `Failed to load tenants/principals: ${err.message}`;
  console.error(err);
});
