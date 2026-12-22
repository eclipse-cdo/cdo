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
    baselineValid: false,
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
      && state.baselineValid
      && currentContextMatchesLoaded()
      && !state.busy
      && state.recovery === null;
  }

  function syncControls() {
    const contextMatches = currentContextMatchesLoaded();
    const locked = state.busy || state.recovery !== null || !state.baselineValid;

    for (const control of document.querySelectorAll(".model-control")) {
      control.disabled = locked || !contextMatches || control.dataset.canWrite !== "true";
    }

    byId("commit").disabled = locked || !contextMatches || !state.dirty || !state.graph;
    byId("reload").disabled = state.busy || !contextIsRecoverable(readConnectionContext());
    byId("discard").disabled = state.busy || !state.dirty;
    byId("connect").disabled = state.busy || state.recovery !== null;
    byId("settingsToggle").disabled = false;

    for (const id of ["service", "repository", "resource", "token"]) {
      byId(id).disabled = state.busy || state.recovery !== null;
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
    const capabilities = await request(context, "GET", `${apiBase(context)}/capabilities`);
    const limits = capabilities.limits;
    if (!isValidLimit(limits?.maxContainmentDepth, 0) || !isValidLimit(limits?.defaultCollectionLimit, 1)
        || !isValidLimit(limits?.maxCollectionLimit, 1) || !isValidLimit(limits?.maxCollectionOffset, 0)
        || limits.maxCollectionLimit !== -1 && limits.defaultCollectionLimit !== -1
          && limits.defaultCollectionLimit > limits.maxCollectionLimit) {
      throw new Error("The REST service returned invalid graph limits.");
    }
    const containmentDepth = Math.min(16, limits.maxContainmentDepth === -1 ? 16 : limits.maxContainmentDepth);
    const url = `${repositoryURL(context)}/resources?path=${encodeResourcePath(context.resource)}`
      + `&depth=${containmentDepth}&metadata=identity,permission`;

    try {
      return completeCompanyGraph(context, await readCompleteGraph(context, url, capabilities, undefined, undefined, containmentDepth), capabilities);
    } catch (error) {
      // Only the REST service's explicit unknown-resource error means that initialization is appropriate.
      if (error.status !== 404 || error.body?.code !== "unknown-resource" || !allowInitialization) throw error;
      await initializeCompany(context);
      return completeCompanyGraph(context, await readCompleteGraph(context, url, capabilities, undefined, undefined, containmentDepth), capabilities);
    }
  }

  async function readCompleteGraph(context, firstURL, capabilities, accumulator, expectedRootID, containmentDepth) {
    const limits = capabilities.limits;
    const configuredPageSize = limits.defaultCollectionLimit === -1 ? 100 : limits.defaultCollectionLimit;
    const pageSize = limits.maxCollectionLimit === -1
      ? configuredPageSize : Math.min(configuredPageSize, limits.maxCollectionLimit);
    const initialURL = appendQueryParameters(firstURL, { collectionLimit: pageSize });

    const merged = accumulator || {
      $root: null,
      $snapshot: null,
      $objects: new Map(),
      $truncated: [],
      $collections: new Map(),
      $pendingPages: [],
      $queuedPages: new Set(),
      $loadedPages: new Set(),
      $requestCount: 0
    };
    let requestCount = 0;
    const firstResponseIsInitial = merged.$snapshot === null;
    let initial;
    requestCount++;
    try {
      initial = await request(context, "GET", initialURL);
    } catch (error) {
      if (!isGraphLimitError(error)) throw error;
      if (containmentDepth === 0) throw graphLimitFailure(error);

      requestCount++;
      try {
        initial = await request(context, "GET", replaceQueryParameter(initialURL, "depth", 0));
      } catch (reducedError) {
        if (isGraphLimitError(reducedError)) throw graphLimitFailure(reducedError);
        throw reducedError;
      }
    }

    validatePageSize(initial, pageSize);
    mergeGraphPage(initial, 0, merged, merged.$collections, merged.$pendingPages, merged.$queuedPages,
      firstResponseIsInitial, expectedRootID);

    while (merged.$pendingPages.length > 0) {
      const task = merged.$pendingPages.shift();
      const key = JSON.stringify([task.object, task.feature, task.offset]);
      merged.$queuedPages.delete(key);
      if (merged.$loadedPages.has(key)) throw new Error(`The graph repeated page ${key}.`);
      merged.$loadedPages.add(key);
      if (limits.maxCollectionOffset !== -1 && task.offset > limits.maxCollectionOffset) {
        throw new Error(`The Company graph needs collection offset ${task.offset}, beyond the configured limit.`);
      }

      const objectURL = `${repositoryURL(context)}/objects/${encodeURIComponent(task.object)}`;
      const pageURL = appendQueryParameters(objectURL, {
        depth: 0,
        referenceDepth: 0,
        features: task.feature,
        collectionLimit: pageSize,
        offset: task.offset,
        metadata: "identity,permission",
        ...snapshotQuery(merged.$snapshot)
      });
      let page;
      try {
        page = await request(context, "GET", pageURL);
      } catch (error) {
        if (isGraphLimitError(error)) throw graphLimitFailure(error);
        throw error;
      }

      requestCount++;
      validatePageSize(page, pageSize);
      mergeGraphPage(page, task.offset, merged, merged.$collections, merged.$pendingPages, merged.$queuedPages,
        false, task.object, task.feature);
    }

    for (const [key, collection] of merged.$collections) {
      if (collection.values.size !== collection.available) {
        throw new Error(`The Company graph is incomplete: collection ${key} has missing page ranges.`);
      }

      const [objectID, feature] = JSON.parse(key);
      const object = merged.$objects.get(objectID);
      if (!object) throw new Error(`The Company graph is incomplete: collection owner ${objectID} is missing.`);
      object.$features[feature] = Array.from({ length: collection.available }, (_, index) => {
        if (!collection.values.has(index)) throw new Error(`The Company graph is incomplete: collection ${key} has a gap at ${index}.`);
        return collection.values.get(index);
      });
    }

    merged.$requestCount += requestCount;
    return merged;
  }

  async function completeCompanyGraph(context, data, capabilities) {
    const companyPackage = "http://www.eclipse.org/emf/CDO/examples/company/1.0.0";
    const resourceID = data.$root.$ref;
    const resource = data.$objects.get(resourceID);
    if (!resource) throw new Error("The resource graph omitted its root resource object.");

    const snapshot = data.$snapshot;
    const containmentDepth = Math.min(16, capabilities.limits.maxContainmentDepth === -1
      ? 16 : capabilities.limits.maxContainmentDepth);
    const relevantIDs = new Set([resourceID]);
    let company = null;
    for (const reference of requiredReferences(resource, "contents")) {
      const object = await readObject(reference.$ref);
      if (object.$type?.package === companyPackage && object.$type?.name === "Company") {
        company = object;
        relevantIDs.add(object.$id);
        break;
      }
    }

    if (!company) throw new Error("The resource does not contain a readable Company object.");

    const loadedCategories = new Set();
    const loadedProducts = new Set();
    const pendingCategories = [];

    for (const reference of requiredReferences(company, "categories")) pendingCategories.push(reference.$ref);

    while (pendingCategories.length > 0) {
      const categoryID = pendingCategories.shift();
      if (loadedCategories.has(categoryID)) continue;
      loadedCategories.add(categoryID);
      relevantIDs.add(categoryID);

      const category = await readObject(categoryID, "name,products,categories");
      if (category.$type?.package !== companyPackage || category.$type?.name !== "Category") {
        throw new Error(`The Company graph expected Category ${categoryID}.`);
      }

      for (const reference of requiredReferences(category, "products")) {
        const productID = reference.$ref;
        if (loadedProducts.has(productID)) continue;
        loadedProducts.add(productID);
        relevantIDs.add(productID);

        const product = await readObject(productID, "name,price,vat");
        if (product.$type?.package !== companyPackage || product.$type?.name !== "Product") {
          throw new Error(`The Company graph expected Product ${productID}.`);
        }
      }

      for (const reference of requiredReferences(category, "categories")) pendingCategories.push(reference.$ref);
    }

    if (!snapshot.auditing && data.$requestCount > 1) {
      await verifyNonAuditedGraph(context, data, relevantIDs);
    }

    return data;

    async function readObject(objectID, features) {
      const alreadyLoaded = data.$objects.get(objectID);
      const requiredFeatures = features ? features.split(",") : [];
      if (alreadyLoaded && requiredFeatures.every(feature => Object.hasOwn(alreadyLoaded.$features || {}, feature))) return alreadyLoaded;

      const url = `${repositoryURL(context)}/objects/${encodeURIComponent(objectID)}`;
      const objectURL = appendQueryParameters(url, {
        depth: capabilities.limits.maxContainmentDepth,
        referenceDepth: 0,
        metadata: "identity,permission",
        ...snapshotQuery(snapshot)
      });

      await readCompleteGraph(context, objectURL, capabilities, data, objectID, containmentDepth);
      const object = data.$objects.get(objectID);
      if (!object) throw new Error(`The REST service omitted requested object ${objectID}.`);
      return object;
    }
  }

  function requiredReferences(object, feature) {
    const values = object.$features?.[feature];
    if (!Array.isArray(values)) throw new Error(`The Company graph omitted required collection ${object.$id}.${feature}.`);
    return values.map(reference => {
      if (!reference || typeof reference.$ref !== "string") {
        throw new Error(`The Company graph contains an invalid reference in ${object.$id}.${feature}.`);
      }

      return reference;
    });
  }

  function validatePageSize(page, pageSize) {
    if (!page || !Array.isArray(page.$objects) || !Array.isArray(page.$truncated)) {
      throw new Error("The REST service returned an invalid Company graph response.");
    }

    const descriptors = new Set();
    for (const entry of page.$truncated) {
      if (!entry || typeof entry.object !== "string" || typeof entry.feature !== "string"
          || !Number.isInteger(entry.returned) || entry.returned < 0) {
        throw new Error("The REST service returned an invalid collection paging descriptor.");
      }

      if (entry.returned > pageSize) throw new Error("The REST service exceeded the configured collection page size.");
      descriptors.add(JSON.stringify([entry.object, entry.feature]));
    }

    for (const object of page.$objects) {
      for (const [feature, values] of Object.entries(object.$features || {})) {
        if (Array.isArray(values) && values.length > pageSize
            && !descriptors.has(JSON.stringify([object.$id, feature]))) {
          throw new Error(`The REST service returned an unpaged oversized collection ${object.$id}.${feature}.`);
        }
      }
    }
  }

  function mergeGraphPage(page, requestedOffset, merged, collections, pendingPages, queuedPages, initial, expectedRootID, expectedFeature) {
    if (!page || !Array.isArray(page.$objects) || !Array.isArray(page.$truncated) || !page.$snapshot || !page.$root) {
      throw new Error("The REST service returned an invalid Company graph page.");
    }

    if (merged.$snapshot === null) {
      merged.$snapshot = page.$snapshot;
      merged.$root = page.$root;
    } else if (snapshotBranchPath(merged.$snapshot) !== snapshotBranchPath(page.$snapshot)
        || merged.$snapshot.auditing !== page.$snapshot.auditing
        || merged.$snapshot.auditing && snapshotTimestamp(merged.$snapshot) !== snapshotTimestamp(page.$snapshot)) {
      throw new Error("The Company graph changed its snapshot while pages were being loaded.");
    }

    if (initial && JSON.stringify(merged.$root) !== JSON.stringify(page.$root)
        || !initial && page.$root.$ref !== expectedRootID) {
      throw new Error("The REST service returned a page for an unexpected graph root.");
    }

    const truncations = new Map();
    for (const entry of page.$truncated) {
      if (!entry || typeof entry.object !== "string" || typeof entry.feature !== "string"
          || !Number.isInteger(entry.available) || !Number.isInteger(entry.offset) || !Number.isInteger(entry.returned)) {
        throw new Error("The REST service returned an invalid collection truncation record.");
      }

      const key = JSON.stringify([entry.object, entry.feature]);
      if (truncations.has(key)) throw new Error(`The REST service repeated a truncation record for ${key}.`);
      if (expectedFeature && (entry.object !== expectedRootID || entry.feature !== expectedFeature)) {
        throw new Error("The REST service returned a page for a different object or feature.");
      }
      if (entry.offset !== Math.min(requestedOffset, entry.available) || entry.returned < 0) {
        throw new Error(`The REST service returned an inconsistent range for ${key}.`);
      }

      const end = entry.offset + entry.returned;
      if (entry.nextOffset !== undefined) {
        if (entry.returned === 0 || entry.nextOffset !== end || entry.nextOffset <= entry.offset || entry.nextOffset >= entry.available) {
          throw new Error(`The REST service returned a non-progressing page for ${key}.`);
        }

        const pageKey = JSON.stringify([entry.object, entry.feature, entry.nextOffset]);
        if (!queuedPages.has(pageKey)) {
          queuedPages.add(pageKey);
          pendingPages.push({ object: entry.object, feature: entry.feature, offset: entry.nextOffset });
        }
      } else if (end !== entry.available) {
        throw new Error(`The REST service omitted a required page for ${key}.`);
      }

      truncations.set(key, entry);
    }

    if (expectedFeature && !truncations.has(JSON.stringify([expectedRootID, expectedFeature]))) {
      throw new Error("The REST service omitted the paging descriptor for a requested collection slice.");
    }

    const representedCollections = new Set();
    for (const incoming of page.$objects) {
      const identity = revisionIdentity(incoming);
      if (!incoming || typeof incoming.$id !== "string" || !incoming.$type || !identity
          || !["NONE", "READ", "WRITE"].includes(incoming.$meta.permission)
          || !incoming.$features || typeof incoming.$features !== "object") {
        throw new Error("The Company graph is missing required revision or permission metadata.");
      }

      const existing = merged.$objects.get(incoming.$id);
      if (!existing) {
        merged.$objects.set(incoming.$id, structuredClone(incoming));
        for (const [feature, values] of Object.entries(incoming.$features)) {
          if (Array.isArray(values)) mergeCollection(incoming, feature, values, truncations, collections, representedCollections);
        }

        continue;
      }

      const existingIdentity = revisionIdentity(existing);
      if (!existingIdentity || JSON.stringify(existing.$type) !== JSON.stringify(incoming.$type)
          || JSON.stringify(existingIdentity) !== JSON.stringify(identity)
          || existing.$meta.permission !== incoming.$meta.permission) {
        throw new Error(`The Company graph revision changed while pages were being loaded: ${incoming.$id}.`);
      }

      for (const [feature, value] of Object.entries(incoming.$features)) {
        if (Array.isArray(value)) {
          mergeCollection(incoming, feature, value, truncations, collections, representedCollections);
        } else if (Object.hasOwn(existing.$features, feature)
            && JSON.stringify(existing.$features[feature]) !== JSON.stringify(value)) {
          throw new Error(`The Company graph returned inconsistent values for ${incoming.$id}.${feature}.`);
        } else {
          existing.$features[feature] = structuredClone(value);
        }
      }

      for (const name of incoming.$unset || []) {
        if (!existing.$unset) existing.$unset = [];
        if (!existing.$unset.includes(name)) existing.$unset.push(name);
      }
    }

    for (const key of truncations.keys()) {
      if (!representedCollections.has(key)) throw new Error(`The REST service returned a truncation record without its collection: ${key}.`);
    }
  }

  function mergeCollection(object, feature, values, truncations, collections, representedCollections) {
    const key = JSON.stringify([object.$id, feature]);
    representedCollections.add(key);
    const descriptor = truncations.get(key);
    const start = descriptor ? descriptor.offset : 0;
    const available = descriptor ? descriptor.available : values.length;
    if (descriptor && descriptor.returned !== values.length) throw new Error(`The REST service returned an inconsistent item count for ${key}.`);

    let collection = collections.get(key);
    if (!collection) {
      collection = { available, values: new Map() };
      collections.set(key, collection);
    } else if (collection.available !== available) {
      throw new Error(`The REST service returned inconsistent collection sizes for ${key}.`);
    }

    for (let index = 0; index < values.length; index++) {
      const absoluteIndex = start + index;
      if (absoluteIndex >= available) throw new Error(`The REST service returned an out-of-range item for ${key}.`);
      if (collection.values.has(absoluteIndex)
          && JSON.stringify(collection.values.get(absoluteIndex)) !== JSON.stringify(values[index])) {
        throw new Error(`The REST service returned conflicting overlapping pages for ${key}.`);
      }

      collection.values.set(absoluteIndex, structuredClone(values[index]));
    }

  }

  function encodeResourcePath(path) {
    return path.split("/").map(encodeURIComponent).join("/");
  }

  function snapshotBranchPath(snapshot) {
    const branchPath = snapshot?.branchPoint?.branch?.path;
    if (typeof branchPath !== "string" || !branchPath) throw new Error("The REST service returned an invalid graph snapshot branch.");
    return branchPath;
  }

  function snapshotTimestamp(snapshot) {
    const timestamp = snapshot?.branchPoint?.timestamp;
    if (!Number.isInteger(timestamp) || timestamp < 0) throw new Error("The REST service returned an invalid graph snapshot timestamp.");
    return timestamp;
  }

  function snapshotQuery(snapshot) {
    const query = { branchPath: snapshotBranchPath(snapshot) };
    if (snapshot.auditing) query.timestamp = snapshotTimestamp(snapshot);
    return query;
  }

  function revisionIdentity(object) {
    const identity = object?.$meta?.identity;
    const branchPoint = identity?.branchPoint;
    const branchPath = branchPoint?.branch?.path;
    if (!identity || typeof identity.objectId !== "string" || identity.objectId !== object.$id
        || !branchPoint || typeof branchPath !== "string" || !branchPath
        || !Number.isInteger(branchPoint.timestamp) || branchPoint.timestamp < 0
        || !Number.isInteger(identity.version) || identity.version < 0) return null;

    return {
      objectId: identity.objectId,
      branchPath,
      timestamp: branchPoint.timestamp,
      version: identity.version
    };
  }

  async function verifyNonAuditedGraph(context, data, relevantIDs) {
    for (const id of relevantIDs) {
      const object = data.$objects.get(id);
      if (!object) throw new Error(`The Company graph cannot verify missing object ${id}.`);
      if (object.$id.startsWith("tmp:")) continue;
      const url = `${repositoryURL(context)}/objects/${encodeURIComponent(object.$id)}`;
      const verificationURL = appendQueryParameters(url, {
        depth: 0,
        features: "__rest_consistency_probe__",
        metadata: "identity,permission",
        ...snapshotQuery(data.$snapshot)
      });
      const response = await request(context, "GET", verificationURL);
      const verified = response?.$objects?.find(candidate => candidate.$id === object.$id);
      if (!verified?.$meta || JSON.stringify(revisionIdentity(verified)) !== JSON.stringify(revisionIdentity(object))
          || verified.$meta.permission !== object.$meta.permission) {
        throw new Error(`The Company graph changed while non-audited revisions were being assembled: ${object.$id}.`);
      }
    }
  }

  function appendQueryParameters(url, values) {
    const query = Object.entries(values)
      .filter(([, value]) => value !== undefined && value !== null)
      .map(([name, value]) => `${encodeURIComponent(name)}=${encodeURIComponent(String(value))}`)
      .join("&");
    return query ? `${url}${url.includes("?") ? "&" : "?"}${query}` : url;
  }

  function isValidLimit(value, minimum) {
    return Number.isInteger(value) && (value === -1 || value >= minimum);
  }

  function isGraphLimitError(error) {
    return error?.status === 413
      && (error.body?.code === "graph-limit-exceeded" || error.body?.code === "graph-value-limit-exceeded");
  }

  function graphLimitFailure(error) {
    const failure = new Error(`The depth=0 graph request still exceeds a configured graph limit (${error.body.code}).`);
    failure.status = error.status;
    failure.body = error.body;
    return failure;
  }

  function replaceQueryParameter(url, name, value) {
    const separator = url.indexOf("?");
    if (separator < 0) return appendQueryParameters(url, { [name]: value });

    const path = url.slice(0, separator);
    const parameters = url.slice(separator + 1).split("&").map(parameter => {
      const equals = parameter.indexOf("=");
      const parameterName = decodeURIComponent(equals < 0 ? parameter : parameter.slice(0, equals));
      return parameterName === name
        ? `${encodeURIComponent(name)}=${encodeURIComponent(String(value))}` : parameter;
    });
    return `${path}?${parameters.join("&")}`;
  }

  async function initializeCompany(context) {
    const path = context.resource.replace(/^\/+|\/+$/g, "");
    if (!path || path.includes("/")) {
      throw new Error("Fresh-repository initialization currently requires a top-level resource path such as /company.");
    }

    const companyPackage = "http://www.eclipse.org/emf/CDO/examples/company/1.0.0";
    const resourcePackage = "http://www.eclipse.org/emf/CDO/Eresource/4.0.0";
    const operations = [
      { op: "create", id: "tmp:resource", type: { package: resourcePackage, name: "CDOResource" }, container: "/", feature: "contents" },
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
    if (!data || !(data.$objects instanceof Map || Array.isArray(data.$objects))
        || !data.$snapshot || !data.$snapshot.branchPoint
        || typeof data.$snapshot.branchPoint.branch?.path !== "string") {
      throw new Error("The REST service returned an incomplete Company graph snapshot.");
    }

    const objects = data.$objects instanceof Map ? [...data.$objects.values()] : data.$objects;
    const objectsById = new Map(objects.map(object => [object.$id, object]));
    const company = objects.find(object => object.$type?.name === "Company");
    if (!company) throw new Error("The resource does not contain a readable Company object.");

    function metadata(object) {
      const meta = object.$meta;
      const identity = revisionIdentity(object);
      if (!meta || !identity || !["READ", "WRITE"].includes(meta.permission)) {
        throw new Error(`The REST service omitted required revision or permission metadata for ${object.$id}.`);
      }

      return { id: object.$id, version: identity.version, branchPath: identity.branchPath, permission: meta.permission };
    }

    function featureValues(object, name) {
      const features = object.$features;
      if (!features || !Object.hasOwn(features, name) || !Array.isArray(features[name])) {
        throw new Error(`The Company graph omitted required collection ${object.$id}.${name}.`);
      }

      return features[name];
    }

    function resolveReferences(object, feature) {
      return featureValues(object, feature)
        .map(reference => {
          if (!reference || typeof reference.$ref !== "string") {
            throw new Error(`The Company graph contains an invalid reference in ${object.$id}.${feature}.`);
          }

          const target = objectsById.get(reference.$ref);
          if (!target) throw new Error(`The Company graph is missing referenced object ${reference.$ref}.`);
          return target;
        });
    }

    function decodeProduct(product) {
      if (!product.$features || !Object.hasOwn(product.$features, "name")
          || !Object.hasOwn(product.$features, "price") || !Object.hasOwn(product.$features, "vat")) {
        throw new Error(`The Company graph omitted required Product features for ${product.$id}.`);
      }

      return {
        ...metadata(product),
        name: product.$features.name,
        price: product.$features.price,
        vat: product.$features.vat
      };
    }

    function decodeCategory(category) {
      if (!category.$features || !Object.hasOwn(category.$features, "name")) {
        throw new Error(`The Company graph omitted the Category name for ${category.$id}.`);
      }

      return {
        ...metadata(category),
        name: category.$features.name,
        products: resolveReferences(category, "products").map(decodeProduct),
        categories: resolveReferences(category, "categories").map(decodeCategory)
      };
    }

    if (!company.$features || !Object.hasOwn(company.$features, "name")) {
      throw new Error(`The Company graph omitted the Company name for ${company.$id}.`);
    }

    return {
      ...metadata(company),
      commitBranchPath: snapshotBranchPath(data.$snapshot),
      name: company.$features.name,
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

  function formatPrice(value) {
    const number = Number(value);
    return Number.isFinite(number) ? number.toFixed(2) : String(value ?? "");
  }

  function createPriceInput(product, hasWritePermission) {
    const input = document.createElement("input");
    const displayedPrice = () => formatPrice(product.price);
    input.value = displayedPrice();
    input.type = "number";
    input.step = "0.01";
    input.className = "price model-control";
    input.dataset.canWrite = String(hasWritePermission);
    input.disabled = !canEdit({ local: false, permission: hasWritePermission ? "WRITE" : "READ" });
    input.addEventListener("change", () => {
      if (!canEdit({ local: false, permission: hasWritePermission ? "WRITE" : "READ" })) return;

      const text = input.value.trim();
      if (!text) {
        input.value = displayedPrice();
        return;
      }

      const parsed = Number(text);
      if (!Number.isFinite(parsed) || parsed === Number(displayedPrice())) {
        input.value = displayedPrice();
        return;
      }

      const edited = Math.fround(parsed);
      if (!Number.isFinite(edited) || Object.is(edited, Math.fround(product.price))) {
        input.value = displayedPrice();
        return;
      }

      product.price = edited;
      updateDirtyState();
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
    price.append(createPriceInput(product, productCanWrite));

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
      if (!object || object.local === true) return;
      const baselineObject = baselineObjects.get(object.id);
      if (!baselineObject || !baselineObject.id || !Number.isInteger(baselineObject.version)
          || typeof baselineObject.branchPath !== "string" || !baselineObject.branchPath
          || typeof baseline.commitBranchPath !== "string" || !baseline.commitBranchPath) {
        throw new Error(`Cannot safely commit ${object.id || "an object"}: the authoritative baseline is missing branch/version metadata.`);
      }

      expectedVersions[baselineObject.id] = baselineObject.branchPath === baseline.commitBranchPath
        ? baselineObject.version
        : { branch: baselineObject.branchPath, version: baselineObject.version };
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
    state.baselineValid = true;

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
    state.baselineValid = false;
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
    if (state.busy || state.recovery || !state.baselineValid || !state.graph || !state.dirty) return;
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
      state.baselineValid = false;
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
