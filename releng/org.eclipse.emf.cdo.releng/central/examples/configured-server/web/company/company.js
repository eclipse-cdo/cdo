(() => {
  const byId = id => document.getElementById(id);
  const defaults = {
    service: "/cdo",
    repository: "company",
    resource: "/company"
  };

  const state = {
    graph: null,
    baseline: null,
    loadedContext: null,
    dirty: false,
    busy: false,
    connectionStatus: "Not connected",
    recovery: null,
    activity: []
  };

  function readConnectionContext() {
    const enteredService = byId("service").value.trim().replace(/\/$/, "");
    const serviceURL = new URL(
      /^https?:\/\//i.test(enteredService)
        ? enteredService
        : `${location.origin}${enteredService}`,
      location.href
    ).href.replace(/\/$/, "");

    return {
      serviceURL,
      repository: byId("repository").value.trim(),
      resource: byId("resource").value.trim(),
      token: byId("token").value.trim()
    };
  }

  function sameContext(left, right) {
    return left !== null && right !== null
      && left.serviceURL === right.serviceURL
      && left.repository === right.repository
      && left.resource === right.resource
      && left.token === right.token;
  }

  function currentContextMatchesLoaded() {
    return sameContext(readConnectionContext(), state.loadedContext);
  }

  function contextIsRecoverable(context) {
    return state.recovery === null || sameContext(state.recovery.context, context);
  }

  function apiBase(context) {
    return `${context.serviceURL}/api/cdo/v1`;
  }

  function repositoryURL(context) {
    return `${apiBase(context)}/repositories/${encodeURIComponent(context.repository)}`;
  }

  function setNotice(message, kind = "") {
    byId("notice").textContent = message;
    byId("notice").className = `notice ${kind}`;
  }

  function setBusy(operation) {
    state.busy = operation !== null;
    document.body.classList.toggle("busy", state.busy);
    byId("connection").textContent = operation || state.connectionStatus;
    syncControls();
  }

  function setConnectionStatus(status) {
    state.connectionStatus = status;
    if (!state.busy) byId("connection").textContent = status;
  }

  function canWrite(object) {
    return object.local === true || object.permission === "WRITE";
  }

  function canEdit(object) {
    return canWrite(object)
      && currentContextMatchesLoaded()
      && !state.busy
      && state.recovery === null;
  }

  function syncControls() {
    const contextMatches = currentContextMatchesLoaded();
    const locked = state.busy || state.recovery !== null;

    for (const control of document.querySelectorAll(".model-control")) {
      control.disabled = locked || !contextMatches || control.dataset.canWrite !== "true";
    }

    byId("commit").disabled = locked || !contextMatches || !state.dirty || !state.graph;
    byId("reload").disabled = state.busy || !contextIsRecoverable(readConnectionContext());
    byId("discard").disabled = state.busy || !state.dirty;
    byId("connect").disabled = locked;
    byId("settingsToggle").disabled = state.busy;

    for (const id of ["service", "repository", "resource", "token"]) {
      byId(id).disabled = locked;
    }

    byId("addCategory").disabled = locked || !contextMatches || !state.graph || !canEdit(state.graph);
    byId("pending").textContent = state.recovery
      ? state.recovery.message
      : state.dirty
        ? "● Pending local changes"
        : "No pending changes";
  }

  function requestHeaders(context, hasBody) {
    const headers = { Accept: "application/json" };
    if (hasBody) headers["Content-Type"] = "application/json";
    if (context.token) headers.Authorization = `Bearer ${context.token}`;
    return headers;
  }

  async function request(context, method, url, body) {
    const started = performance.now();
    const options = { method, headers: requestHeaders(context, body !== undefined) };
    if (body !== undefined) options.body = JSON.stringify(body);

    let response;
    let responseBody = null;
    let failure = null;

    try {
      response = await fetch(url, options);
      const text = await response.text();
      try {
        responseBody = text ? JSON.parse(text) : null;
      } catch {
        responseBody = text;
      }

      if (!response.ok) {
        failure = new Error(responseBody?.detail || responseBody?.title || `HTTP ${response.status}`);
        failure.status = response.status;
        failure.body = responseBody;
      }
    } catch (error) {
      failure = error;
    }

    // Authorization headers and the token are deliberately excluded from the activity record.
    appendActivity({
      method,
      url,
      body,
      status: response?.status ?? "Network error",
      duration: Math.round(performance.now() - started),
      response: responseBody
    });

    if (failure) throw failure;
    return responseBody;
  }

  function appendActivity(entry) {
    state.activity.unshift(entry);
    state.activity.length = Math.min(state.activity.length, 60);
    renderActivityLog();
  }

  function renderActivityLog() {
    const host = byId("log");
    host.replaceChildren();

    for (const entry of state.activity) {
      const section = document.createElement("section");
      section.className = "entry";

      const heading = document.createElement("div");
      heading.className = "entry-head";
      heading.textContent = `${entry.method} ${entry.url} · ${entry.duration} ms`;

      const status = document.createElement("span");
      status.className = "status";
      status.textContent = String(entry.status);
      heading.append(status);
      section.append(heading);

      for (const [label, value] of [["Request", entry.body], ["Response", entry.response]]) {
        if (value === undefined || value === null) continue;

        const pre = document.createElement("pre");
        pre.textContent = `${label}\n${JSON.stringify(value, null, 2)}`;
        section.append(pre);
      }

      host.append(section);
    }
  }

  async function readGraph(context, allowInitialization) {
    const url = `${repositoryURL(context)}/resources?path=${encodeURIComponent(context.resource)}&depth=16&metadata=version,permission`;

    try {
      return await request(context, "GET", url);
    } catch (error) {
      // Only the REST service's explicit unknown-resource error means that initialization is appropriate.
      if (error.status !== 404 || error.body?.code !== "unknown-resource" || !allowInitialization) throw error;
      await initializeCompany(context);
      return request(context, "GET", url);
    }
  }

  async function initializeCompany(context) {
    const path = context.resource.replace(/^\/+|\/+$/g, "");
    if (!path || path.includes("/")) {
      throw new Error("Fresh-repository initialization currently requires a top-level resource path such as /company.");
    }

    const companyPackage = "http://www.eclipse.org/emf/CDO/examples/company/1.0.0";
    const resourcePackage = "http://www.eclipse.org/emf/CDO/Eresource/4.0.0";
    const operations = [
      { op: "create", id: "tmp:resource", type: { package: resourcePackage, name: "CDOResource" }, container: "$root", feature: "contents" },
      { op: "set", object: "tmp:resource", feature: "name", value: path },
      { op: "create", id: "tmp:company", type: { package: companyPackage, name: "Company" }, resource: "tmp:resource" },
      { op: "set", object: "tmp:company", feature: "name", value: "Example Company" },
      { op: "create", id: "tmp:category", type: { package: companyPackage, name: "Category" }, container: "tmp:company", feature: "categories" },
      { op: "set", object: "tmp:category", feature: "name", value: "Hardware" },
      { op: "create", id: "tmp:keyboard", type: { package: companyPackage, name: "Product" }, container: "tmp:category", feature: "products" },
      { op: "set", object: "tmp:keyboard", feature: "name", value: "Keyboard" },
      { op: "set", object: "tmp:keyboard", feature: "price", value: 49.95 },
      { op: "set", object: "tmp:keyboard", feature: "vat", value: "vat15" },
      { op: "create", id: "tmp:mouse", type: { package: companyPackage, name: "Product" }, container: "tmp:category", feature: "products" },
      { op: "set", object: "tmp:mouse", feature: "name", value: "Mouse" },
      { op: "set", object: "tmp:mouse", feature: "price", value: 19.95 },
      { op: "set", object: "tmp:mouse", feature: "vat", value: "vat15" }
    ];

    try {
      await request(context, "POST", `${repositoryURL(context)}/commits`, { operations });
    } catch (error) {
      if (error.status === undefined || error.status >= 500) {
        requireRecovery(context, "Company initialization outcome is unknown. Reload this repository before continuing.");
      }

      throw error;
    }
  }

  function decodeGraph(data) {
    const objects = data.$objects || [];
    const objectsById = new Map(objects.map(object => [object.$id, object]));
    const company = objects.find(object => object.$type?.name === "Company");
    if (!company) throw new Error("The resource does not contain a readable Company object.");

    function featureValues(object, name) {
      const value = object.$features?.[name];
      return Array.isArray(value) ? value : [];
    }

    function resolveReferences(object, feature) {
      return featureValues(object, feature)
        .map(reference => objectsById.get(reference?.$ref))
        .filter(Boolean);
    }

    function decodeProduct(product) {
      return {
        id: product.$id,
        version: product.$meta?.version,
        permission: product.$meta?.permission || "NONE",
        name: product.$features?.name || "",
        price: product.$features?.price ?? 0,
        vat: product.$features?.vat || "vat15"
      };
    }

    function decodeCategory(category) {
      return {
        id: category.$id,
        version: category.$meta?.version,
        permission: category.$meta?.permission || "NONE",
        name: category.$features?.name || "",
        products: resolveReferences(category, "products").map(decodeProduct),
        categories: resolveReferences(category, "categories").map(decodeCategory)
      };
    }

    return {
      id: company.$id,
      version: company.$meta?.version,
      permission: company.$meta?.permission || "NONE",
      name: company.$features?.name || "",
      categories: resolveReferences(company, "categories").map(decodeCategory)
    };
  }

  function markDirty() {
    state.dirty = true;
    syncControls();
  }

  function createModelInput(value, update, type, hasWritePermission) {
    const input = document.createElement("input");
    input.value = String(value ?? "");
    input.type = type;
    input.className = type === "number" ? "price model-control" : "model-control";
    input.dataset.canWrite = String(hasWritePermission);
    input.disabled = !canEdit({ local: false, permission: hasWritePermission ? "WRITE" : "READ" });
    input.addEventListener("input", () => {
      if (!canEdit({ local: false, permission: hasWritePermission ? "WRITE" : "READ" })) return;

      update(type === "number" ? Number(input.value) : input.value);
      markDirty();
    });
    return input;
  }

  function createModelButton(label, action, hasOperationWritePermission, className = "quiet") {
    const button = document.createElement("button");
    button.className = `${className} model-control`;
    button.textContent = label;
    button.dataset.canWrite = String(hasOperationWritePermission);
    button.disabled = !canEdit({ local: false, permission: hasOperationWritePermission ? "WRITE" : "READ" });
    button.onclick = () => {
      if (!canEdit({ local: false, permission: hasOperationWritePermission ? "WRITE" : "READ" })) return;

      action();
    };
    return button;
  }

  function renderCompany() {
    if (!state.graph) return;

    byId("companyName").replaceChildren(createModelInput(
      state.graph.name,
      value => state.graph.name = value,
      "text",
      state.graph.permission === "WRITE"
    ));

    const editor = byId("editor");
    editor.replaceChildren();
    for (const category of state.graph.categories) editor.append(renderCategory(category, state.graph.categories));
    byId("addCategory").dataset.canWrite = String(canWrite(state.graph));
    syncControls();
  }

  function renderCategory(category, ownerList) {
    const section = document.createElement("section");
    section.className = "category";

    const heading = document.createElement("div");
    heading.className = "category-head";
    heading.append(createModelInput(
      category.name,
      value => category.name = value,
      "text",
      category.local === true || category.permission === "WRITE"
    ));

    const categoryOwner = ownerList === state.graph.categories
      ? state.graph
      : findParentCategory(state.graph, ownerList);
    const canRemoveCategory = canWrite(category) && canWrite(categoryOwner);

    heading.append(createModelButton("Remove category", () => {
      ownerList.splice(ownerList.indexOf(category), 1);
      markDirty();
      renderCompany();
    }, canRemoveCategory));
    section.append(heading);

    const table = document.createElement("table");
    table.className = "products";
    table.innerHTML = "<thead><tr><th>Product</th><th>Price</th><th>VAT</th><th></th></tr></thead>";
    const body = document.createElement("tbody");
    for (const product of category.products) body.append(renderProduct(product, category));
    table.append(body);
    section.append(table);

    const footer = document.createElement("div");
    footer.className = "category-foot";
    footer.append(createModelButton("＋ Add product", () => {
      category.products.push({ id: `local:product:${crypto.randomUUID()}`, local: true, name: "New product", price: 0, vat: "vat15" });
      markDirty();
      renderCompany();
    }, canWrite(category)));
    footer.append(createModelButton("＋ Add subcategory", () => {
      category.categories.push({ id: `local:category:${crypto.randomUUID()}`, local: true, name: "New category", products: [], categories: [] });
      markDirty();
      renderCompany();
    }, canWrite(category)));
    section.append(footer);

    for (const child of category.categories) section.append(renderCategory(child, category.categories));
    return section;
  }

  function findParentCategory(company, childList) {
    function search(categories) {
      for (const category of categories) {
        if (category.categories === childList) return category;
        const parent = search(category.categories);
        if (parent) return parent;
      }

      return null;
    }

    return search(company.categories);
  }

  function renderProduct(product, category) {
    const row = document.createElement("tr");
    const productCanWrite = canWrite(product);
    const canRemoveProduct = productCanWrite && canWrite(category);

    const name = document.createElement("td");
    name.append(createModelInput(product.name, value => product.name = value, "text", productCanWrite));

    const price = document.createElement("td");
    price.append(createModelInput(product.price, value => product.price = value, "number", productCanWrite));

    const vatCell = document.createElement("td");
    const vat = document.createElement("select");
    vat.className = "model-control";
    vat.dataset.canWrite = String(productCanWrite);
    vat.disabled = !canEdit(product);
    for (const [literal, label] of [["vat0", "VAT0"], ["vat7", "VAT7"], ["vat15", "VAT15"]]) {
      const option = document.createElement("option");
      option.value = literal;
      option.textContent = label;
      vat.append(option);
    }
    vat.value = product.vat;
    vat.onchange = () => {
      if (!canEdit(product)) return;

      product.vat = vat.value;
      markDirty();
    };
    vatCell.append(vat);

    const actions = document.createElement("td");
    actions.append(createModelButton("×", () => {
      category.products.splice(category.products.indexOf(product), 1);
      markDirty();
      renderCompany();
    }, canRemoveProduct));

    row.append(name, price, vatCell, actions);
    return row;
  }

  function collectCurrentObjects(graph) {
    const objects = new Map([[graph.id, graph]]);

    function visit(category) {
      objects.set(category.id, category);
      for (const product of category.products) objects.set(product.id, product);
      for (const child of category.categories) visit(child);
    }

    for (const category of graph.categories) visit(category);
    return objects;
  }

  function collectBaselineObjects(graph) {
    return collectCurrentObjects(graph);
  }

  function createCommitOperations(current, baseline) {
    const operations = [];
    const expectedVersions = {};
    const currentObjects = collectCurrentObjects(current);
    const baselineObjects = collectBaselineObjects(baseline);
    const temporaryIDs = new Map();
    let nextTemporaryID = 1;

    function addExpectedVersion(object) {
      if (object && object.local !== true && object.id && Number.isInteger(object.version)) {
        expectedVersions[object.id] = object.version;
      }
    }

    function temporaryID(object, prefix) {
      if (!temporaryIDs.has(object.id)) temporaryIDs.set(object.id, `tmp:${prefix}${nextTemporaryID++}`);
      return temporaryIDs.get(object.id);
    }

    function changed(object, feature) {
      const previous = baselineObjects.get(object.id);
      return !previous || JSON.stringify(previous[feature]) !== JSON.stringify(object[feature]);
    }

    if (changed(current, "name")) {
      addExpectedVersion(current);
      operations.push({ op: "set", object: current.id, feature: "name", value: current.name });
    }

    function addCategory(category, containerID, feature) {
      const categoryID = category.local === true ? temporaryID(category, "category") : category.id;

      if (category.local === true) {
        if (!containerID.startsWith("tmp:")) addExpectedVersion(baselineObjects.get(containerID));
        operations.push({
          op: "create",
          id: categoryID,
          type: { package: COMPANY_PACKAGE, name: "Category" },
          container: containerID,
          feature
        });
        operations.push({ op: "set", object: categoryID, feature: "name", value: category.name });
      } else if (changed(category, "name")) {
        addExpectedVersion(category);
        operations.push({ op: "set", object: categoryID, feature: "name", value: category.name });
      }

      for (const product of category.products) addProduct(product, categoryID);
      for (const child of category.categories) addCategory(child, categoryID, "categories");
    }

    function addProduct(product, categoryID) {
      const productID = product.local === true ? temporaryID(product, "product") : product.id;

      if (product.local === true) {
        if (!categoryID.startsWith("tmp:")) addExpectedVersion(baselineObjects.get(categoryID));
        operations.push({
          op: "create",
          id: productID,
          type: { package: COMPANY_PACKAGE, name: "Product" },
          container: categoryID,
          feature: "products"
        });

        for (const feature of ["name", "price", "vat"]) {
          operations.push({ op: "set", object: productID, feature, value: product[feature] });
        }
      } else {
        for (const feature of ["name", "price", "vat"]) {
          if (!changed(product, feature)) continue;
          addExpectedVersion(product);
          operations.push({ op: "set", object: productID, feature, value: product[feature] });
        }
      }
    }

    for (const category of current.categories) addCategory(category, current.id, "categories");

    const deletedIDs = new Set([...baselineObjects.keys()].filter(id => !currentObjects.has(id)));

    function addDetachedSubtree(root, parent) {
      if (root.local === true) return;
      addExpectedVersion(parent);

      function expectSubtree(object) {
        if (object.local === true) return;
        addExpectedVersion(object);
        if (object.products) for (const product of object.products) expectSubtree(product);
        if (object.categories) for (const child of object.categories) expectSubtree(child);
      }

      expectSubtree(root);
      operations.push({ op: "detach", object: root.id });
    }

    function addDeletedChildren(previous, currentCategory) {
      for (const previousProduct of previous.products) {
        if (deletedIDs.has(previousProduct.id) && currentObjects.has(previous.id)) {
          addDetachedSubtree(previousProduct, previous);
        }
      }

      const currentChildren = new Set(currentCategory?.categories.map(category => category.id) || []);
      for (const previousChild of previous.categories) {
        if (!currentChildren.has(previousChild.id)) {
          addDetachedSubtree(previousChild, previous);
        } else {
          addDeletedChildren(previousChild, currentCategory.categories.find(category => category.id === previousChild.id));
        }
      }
    }

    const currentRootCategories = new Set(current.categories.map(category => category.id));
    for (const previousCategory of baseline.categories) {
      if (!currentRootCategories.has(previousCategory.id)) {
        addDetachedSubtree(previousCategory, baseline);
      } else {
        addDeletedChildren(previousCategory, current.categories.find(category => category.id === previousCategory.id));
      }
    }

    return { operations, expectedVersions };
  }

  function updateDirtyState() {
    state.dirty = JSON.stringify(state.graph) !== JSON.stringify(state.baseline);
    syncControls();
  }

  function discardLocalChanges() {
    if (!state.baseline || state.busy) return;
    state.graph = structuredClone(state.baseline);
    state.dirty = false;
    renderCompany();
    syncControls();
    setNotice(state.recovery
      ? "Local edits discarded. Reload the affected repository to establish its current state before editing again."
      : "Pending edits discarded.");
  }

  function requireRecovery(context, message) {
    state.recovery = { context: structuredClone(context), message };
    syncControls();
    setNotice(message, "error");
  }

  function applyLoadedGraph(context, data) {
    const graph = decodeGraph(data);
    state.graph = graph;
    state.baseline = structuredClone(graph);
    state.loadedContext = structuredClone(context);
    state.dirty = false;

    if (state.recovery && sameContext(state.recovery.context, context)) state.recovery = null;
    renderCompany();
    syncControls();
  }

  async function connectAndLoad() {
    if (state.busy) return;
    const context = readConnectionContext();

    if (state.dirty) {
      setNotice("Discard pending edits explicitly before loading a different connection context.", "error");
      return;
    }

    if (!contextIsRecoverable(context)) {
      setNotice("Reload the repository associated with the uncertain commit before changing connection settings.", "error");
      return;
    }

    await runLoad(context);
  }

  async function runLoad(context) {
    if (state.busy) return;
    setBusy("Loading Company graph…");
    setNotice("Loading persisted Company graph…");

    try {
      const data = await readGraph(context, state.recovery === null);
      applyLoadedGraph(context, data);
      setConnectionStatus("Connected");
      setNotice("Company data loaded.", "success");
    } catch (error) {
      const label = error.status === 401
        ? "Authentication required"
        : error.status === 403
          ? "Access denied"
          : "Connection error";
      setConnectionStatus(label);
      setNotice(`${error.message}${error.status ? ` (HTTP ${error.status})` : ""}`, "error");
    } finally {
      setBusy(null);
      syncControls();
    }
  }

  async function reloadGraph() {
    if (state.busy) return;
    const context = state.recovery ? state.recovery.context : readConnectionContext();

    if (state.dirty && !confirm("Discard pending edits and reload persisted data?")) return;
    if (state.dirty) discardLocalChanges();

    await runLoad(context);
  }

  async function commitChanges() {
    if (state.busy || state.recovery || !state.graph || !state.dirty) return;
    if (!currentContextMatchesLoaded()) {
      setNotice("Connection settings changed. Restore the loaded settings or load a new context before committing.", "error");
      syncControls();
      return;
    }

    const context = structuredClone(state.loadedContext);
    const baseline = structuredClone(state.baseline);
    const { operations, expectedVersions } = createCommitOperations(state.graph, baseline);
    if (operations.length === 0) {
      state.dirty = false;
      syncControls();
      return;
    }

    setBusy("Committing changes…");
    setNotice("Submitting one atomic commit…");

    try {
      const result = await request(context, "POST", `${repositoryURL(context)}/commits`, { expectedVersions, operations });

      // A successful HTTP commit is not yet a safe editing baseline; reload its authoritative graph before editing again.
      state.recovery = {
        context,
        message: "Commit succeeded. Reload persisted data before editing or committing again."
      };
      state.dirty = false;
      syncControls();
      const assigned = Object.keys(result?.idMappings || {}).length;
      setNotice(`Commit succeeded; ${assigned} new object ID${assigned === 1 ? "" : "s"} assigned. Reloading persisted data…`, "success");
      const authoritativeGraph = await readGraph(context, false);
      applyLoadedGraph(context, authoritativeGraph);
      setConnectionStatus("Connected");
      setNotice("Atomic commit succeeded and authoritative data is loaded.", "success");
    } catch (error) {
      if (state.recovery && sameContext(state.recovery.context, context)) {
        // The commit succeeded; only the authoritative graph refresh failed.
        setConnectionStatus("Refresh failed");
        setNotice(`Commit succeeded, but the authoritative reload failed: ${error.message}. Reload before continuing.`, "error");
      } else if (error.status === 409) {
        state.dirty = true;
        setNotice("Commit conflict: repository data changed in another session. Your edits are preserved; reload or discard to continue.", "error");
      } else if (error.status === undefined || error.status >= 500) {
        setConnectionStatus("Commit outcome unknown");
        requireRecovery(context, "Commit outcome is unknown. Do not retry it; reload this repository successfully before editing or committing again.");
      } else {
        state.dirty = true;
        setNotice(error.message, "error");
      }
    } finally {
      setBusy(null);
      syncControls();
    }
  }

  function addCategory(categories = state.graph.categories) {
    if (state.busy || state.recovery || !currentContextMatchesLoaded()) return;
    const owner = categories === state.graph.categories ? state.graph : findParentCategory(state.graph, categories);
    if (!owner || !canEdit(owner)) return;

    categories.push({
      id: `local:category:${crypto.randomUUID()}`,
      local: true,
      name: "New category",
      products: [],
      categories: []
    });
    updateDirtyState();
    renderCompany();
  }

  const COMPANY_PACKAGE = "http://www.eclipse.org/emf/CDO/examples/company/1.0.0";

  for (const [field, value] of Object.entries(defaults)) byId(field).value = value;

  byId("settingsToggle").onclick = () => {
    byId("settings").hidden = !byId("settings").hidden;
  };
  byId("connect").onclick = connectAndLoad;
  byId("reload").onclick = reloadGraph;
  byId("discard").onclick = discardLocalChanges;
  byId("commit").onclick = commitChanges;
  byId("addCategory").onclick = () => addCategory();
  byId("clearLog").onclick = event => {
    event.preventDefault();
    state.activity = [];
    renderActivityLog();
  };

  function connectionSettingsChanged() {
    setConnectionStatus("Settings changed");
    syncControls();
  }

  for (const id of ["service", "repository", "resource", "token"]) {
    byId(id).addEventListener("input", connectionSettingsChanged);
  }

  syncControls();
  runLoad(readConnectionContext());
})();
