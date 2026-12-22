/*
 * Copyright (c) 2026 Eike Stepper (Loehne, Germany) and others.
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *    Eike Stepper - initial API and implementation
 */
package org.eclipse.emf.cdo.doc.programmers;

import org.eclipse.emf.cdo.doc.reference.rest.RESTArchitecture;

/**
 * Developing REST Applications
 * <p>
 * This guide develops a small browser editor against the CDO Graph REST API and explains the application patterns
 * that make edits safe. It covers discovery, graph reads, authentication, atomic commits, optimistic concurrency,
 * and recovery after an uncertain commit result. The examples use CDO's Company model and its configured REST server.
 * <p>
 * For the endpoint and JSON schema reference, see {@link org.eclipse.emf.cdo.doc.reference.rest.RESTAPI REST API}.
 * For the service architecture, see {@link org.eclipse.emf.cdo.doc.reference.rest.RESTArchitecture REST Architecture}.
 * For server setup, see {@link org.eclipse.emf.cdo.doc.operators.Doc03_ConfiguringRESTServices Configuring REST Services}.
 * <p>
 * From the examples root, start the configured server with {@code mvn -pl configured-server -Prest exec:exec}, then
 * open {@code http://127.0.0.1:8081/company/}. The application is served on the same origin as the REST API, mounted
 * at {@code /cdo/api/cdo/v1}. The {@code company} URL alias selects the {@code repo1} repository.
 * <p>
 * <b>Table of Contents</b> {@toc}
 *
 * @author Eike Stepper
 * @number 30
 */
public class Doc30_DevelopingRESTApplications
{
  /**
   * Getting Started
   * <p>
   * Start with {@code GET /cdo/api/cdo/v1/}. The discovery document identifies the service name, preferred API
   * version, supported versions, and capabilities. Then call {@code GET /cdo/api/cdo/v1/repositories} to list the
   * repository aliases available to the caller. A repository entry includes its alias, repository name, and auditing
   * and branching flags. Use the alias in subsequent URLs; the Company example uses {@code company}, which routes to
   * repository {@code repo1}.
   * <pre>{@code
   * GET http://127.0.0.1:8081/cdo/api/cdo/v1/repositories
   *
   * {"repositories":[{"name":"company","repository":"repo1","auditing":false,"branching":false}]}
   * }</pre>
   * <p>
   * The Company page and API share an origin, so the example can use relative Fetch URLs without a CORS preflight.
   * When hosting a separate client, configure the REST service's CORS policy for that exact client origin. Do not put
   * credentials in a query parameter or URL. Use {@code GET /cdo/api/cdo/v1/repositories/company/resources?path=/company}
   * to read the example resource. HTTP resource query paths are URL-encoded one segment at a time: keep structural
   * slash separators literal and encode each name segment independently. JSON commit paths are raw logical CDO paths
   * and are never URL-decoded.
   */
  public class GettingStarted
  {
  }

  /**
   * Service and Repository Capabilities
   * <p>
   * Service capabilities describe operations implemented by the REST service. They do not indicate whether a
   * particular repository can perform them: for example, historical reads are implemented by the service, while a
   * repository must enable auditing to provide historical revisions. Provider enumeration is a separate capability;
   * a lookup-only provider can still serve directly addressed repository routes.
   * <p>
   * Query {@code GET /api/cdo/v1/capabilities} for service functionality and effective resource limits. Query
   * {@code GET /api/cdo/v1/repositories/{alias}} for the selected repository's mode, state, store type, identity
   * generation, auditing, branching, native authentication and authorization, and REST authenticator configuration.
   * The repository information response omits credentials and secret configuration values.
   */
  public class ServiceAndRepositoryCapabilities
  {
  }

  /**
   * Discovering Metamodels
   * <p>
   * Generic clients can enumerate package units with {@code GET /api/cdo/v1/repositories/{alias}/schema/packages}.
   * Supply the exact, URL-encoded {@code nsURI} query parameter to retrieve classifier, inheritance, feature,
   * multiplicity, opposite, persistence, and enum metadata for one registered package. Features include inherited
   * declarations and their defining class. The Ecore endpoint accepts any package URI in a package unit and returns the
   * complete top-level EPackage, including nested packages, as interoperable Ecore XML with
   * {@code GET /api/cdo/v1/repositories/{alias}/schema/ecore?nsURI=...}. It preserves CDO's established cross-resource
   * validation and absolute URI handling. These endpoints read the repository's existing package registry; they do not
   * register or modify metamodels.
   */
  public class DiscoveringMetamodels
  {
  }

  /**
   * External References
   * <p>
   * Internal references use {@code {"$ref":"opaque-cdo-id"}}. A URI-based reference to an object outside the
   * repository uses {@code {"$uri":"https://example.org/model/item"}}. The REST service preserves the URI and
   * does not fetch or resolve it. External references are returned as values and are never expanded as repository
   * graph nodes. External references cannot be used for containment. When a reference declares an opposite, the REST
   * commit updates that opposite only for repository-local targets; an external URI has no local revision to update.
   * Native CDO remains responsible for validating and storing external references, and the URI is not fetched.
   */
  public class ExternalReferences
  {
  }

  /**
   * Branches and Tags
   * <p>
   * Enumerate branches with {@code GET /api/cdo/v1/repositories/{alias}/branches?fromID=0&limit=100}. The limit covers
   * numeric branch ID slots, not the number of branches returned. Deleted or unused IDs can leave a page partly full
   * or empty; follow {@code nextFromID} even after an empty page. Its absence means the processed interval reached the
   * store's highest branch ID. MAIN occupies ID 0 when the first interval includes it. Continue from the returned
   * {@code nextFromID}; branch IDs and paths are distinct, so use {@code /branches/by-id/{id}} or
   * {@code /branches/by-path/{encodedPath}} for lookup. Branch metadata reports {@code head:"HEAD"} as a moving branch
   * point and includes {@code headTimestamp} only when auditing makes the latest visible commit timestamp available.
   * Create a branch with {@code POST /branches} and a JSON body containing {@code name}, {@code baseBranch}, and
   * {@code baseTimestamp}. Rename or delete it through the by-ID or by-path route. Deleting a branch follows native CDO
   * subtree deletion rules.
   * <p>
   * Read tags with {@code GET /tags?branchPath=MAIN&limit=100}, then continue with the returned {@code nextOffset}. Create
   * a tag with {@code POST /tags} and {@code name}, {@code branch}, and {@code timestamp}. Use {@code PATCH /tags/{name}}
   * with a new {@code name} to rename it, or with both {@code branch} and {@code timestamp} to move it. Delete a tag with
   * {@code DELETE /tags/{name}}. All branch and tag state is managed by CDO itself. Administrative writes require an
   * authenticated identity and native repository operation authorization; ordinary REST authentication alone does not
   */
  public class BranchesAndTags
  {
  }

  /**
   * Reading Object Graphs
   * <p>
   * A graph response contains a root reference, snapshot description, object table, and truncation flag. Objects use
   * opaque IDs and logical types; references point to IDs in the object table. A representative response is:
   *
   * <pre>{@code
   * {
   *   "$root": {"$ref": "..."},
   *   "$snapshot": {"branch": "MAIN", "timestamp": 0, "branchPoint": {"branch": {"id": 0, "name": "MAIN", "path": "MAIN"}, "timestamp": 0}, "auditing": false},
   *   "$objects": [{
   *     "$id": "...",
   *     "$type": {"package": "http://www.eclipse.org/emf/CDO/examples/company/1.0.0", "name": "Company"},
   *     "$features": {"name": "Example Company", "categories": [{"$ref": "..."}]},
   *     "$meta": {"identity": {"objectId": "...", "branchPoint": {"branch": {"id": 0, "name": "MAIN", "path": "MAIN"}, "timestamp": 0}, "version": 3}, "permission": "WRITE"}
   *   }, {
   *     "$id": "...",
   *     "$type": {"package": "http://www.eclipse.org/emf/CDO/examples/company/1.0.0", "name": "Category"},
   *     "$features": {"name": "Hardware", "products": [{"$ref": "..."}]}
   *   }, {
   *     "$id": "...",
   *     "$type": {"package": "http://www.eclipse.org/emf/CDO/examples/company/1.0.0", "name": "Product"},
   *     "$features": {"name": "Keyboard", "price": 49.95, "vat": "vat15"}
   *   }],
   *   "$truncated": []
   * }
   * }</pre>
   *
   * Resolve each {@code $ref} through a map keyed by {@code $id}; do not assume object-table order or use object IDs as
   * durable application identifiers. The response retains the required API 1.0 snapshot aliases for compatibility; canonical
   * clients consume {@code $snapshot.branchPoint} instead. Request {@code metadata=identity,permission} when the client needs canonical revision identity for
   * preconditions and permission-aware controls. Other supported metadata includes created, revised, resource,
   * container, containerFeature, and permission.
   * <p>
   * CDO Blob and Clob features appear as {@code {"$lob":{"kind":"blob","id":"...","size":123,"source":{...}}}}.
   * The digest and size identify native content without placing bytes in the graph response. Graph references include
   * a readable source revision and feature so that a later commit can prove authorization to reuse stored content.
   * Upload responses omit {@code source}; uploaded content is instead available to the authenticated identity that
   * uploaded it, for that repository, for 30 minutes or until its first commit attempt.
   * <p>
   * The graph endpoint accepts the canonical {@code branchId} or {@code branchPath} selector (at most one), as well as
   * {@code timestamp}, {@code depth}, {@code referenceDepth},
   * {@code collectionLimit}, {@code offset}, {@code metadata}, and {@code features}. Use {@code collectionLimit} with
   * {@code offset} to page large collections. Each {@code $truncated} entry identifies an object, feature, total size,
   * absolute offset, and returned count; {@code nextOffset} is present while more values remain. Continue from each
   * next offset and assemble values by absolute index, preserving duplicates and order. A non-empty truncation array
   * means the graph is incomplete. For audited repositories, repeat the snapshot's {@code branchPoint.branch.path} and
   * {@code branchPoint.timestamp} on later page requests. Historical timestamps require auditing; branch selection requires
   * branching support. The snapshot identifies the state that was read, while each object's canonical identity and version
   * identify the revision precondition.
   * For example, {@code ?path=/company&depth=4&referenceDepth=1&collectionLimit=50&offset=0&features=name,categories,products}
   * selects a bounded projection. A projection may omit fields that an editor needs; only edit and submit features
   * that were loaded. Containment depth follows resource and model containment; reference depth follows
   * non-containment references and can expose connected objects without making them children of the root.
   */
  public class ReadingObjectGraphs
  {
  }

  /**
   * Committing Changes
   * <p>
   * Submit a single JSON request to {@code POST /repositories/{alias}/commits}. Its operation list is one atomic
   * repository commit. New objects use temporary IDs local to that request; create operations specify the logical
   * type and resource or containment location, and later operations in the same list can refer to those IDs. Commit
   * identifiers have three forms: absolute logical resource paths beginning with {@code /}, batch-local temporary
   * IDs beginning with {@code tmp:}, and opaque CDO IDs. Resource paths identify nodes in the namespace that existed
   * before the batch starts; renames, moves, and newly created paths do not change that mapping within the batch.
   * Paths in JSON retain literal spaces, Unicode, plus signs, and percent signs and are never URL-decoded. Responses
   * continue to use opaque CDO IDs. The root resource can therefore be used directly as the container:
   * <pre>{@code
   * {
   *   "operations": [
   *     {"op":"create", "id":"tmp:resource",
   *      "type":{"package":"http://www.eclipse.org/emf/CDO/Eresource/4.0.0","name":"CDOResource"},
   *      "container":"/", "feature":"contents"},
   *     {"op":"set", "object":"tmp:resource", "feature":"name", "value":"company"},
   *     {"op":"create", "id":"tmp:company",
   *      "type":{"package":"http://www.eclipse.org/emf/CDO/examples/company/1.0.0","name":"Company"},
   *      "resource":"tmp:resource"},
   *     {"op":"set", "object":"tmp:company", "feature":"name", "value":"Example Company"},
   *     {"op":"create", "id":"tmp:category",
   *      "type":{"package":"http://www.eclipse.org/emf/CDO/examples/company/1.0.0","name":"Category"},
   *      "container":"tmp:company", "feature":"categories"},
   *     {"op":"set", "object":"tmp:category", "feature":"name", "value":"Hardware"}
   *   ]
   * }
   * }</pre>
   * The server validates every supplied entry in {@code expectedVersions}; the property is optional and does not have
   * to enumerate every affected object. Clients should provide preconditions for persistent revisions affected by
   * their intended changes. A containment change also affects its persistent owner: creating a child changes the
   * existing owner's revision, while removing or moving a child changes its owner and the persistent child. Detaching
   * a containment object cascades through its containment subtree, so clients should include those persistent
   * revisions too. Temporary objects have no server version and must not appear in the precondition map. A numeric
   * expected version means that version on the selected commit branch. If the object's actual revision is on another
   * branch, send an object containing that actual {@code branch} path name and {@code version}; both fields are compared. A stale branch or version rejects
   * the whole batch with HTTP 409 and code {@code stale-revision}; no partial operation list is applied. The response
   * includes canonical {@code branchPoint}, temporary to persistent {@code idMappings}, and revision identities. For API 1.0
   * compatibility, commit results also continue to include the legacy {@code branch}, {@code timestamp}, revision {@code id},
   * and revision {@code branch} fields alongside those canonical fields. Graph snapshots likewise retain the legacy
   * {@code $snapshot.branch} and {@code $snapshot.timestamp} aliases. New clients should use the canonical fields.
   * <p>
   * Updating a persistent Product uses its branch and version from the baseline graph. When adding a child to an existing
   * Category, include the Category version because its containment feature changes:
   *
   * <pre>{@code
   * {
   *   "expectedVersions": {"product-id": {"branch":"MAIN","version":7}, "category-id": 4},
   *   "operations": [
   *     {"op":"set", "object":"product-id", "feature":"price", "value":59.95},
   *     {"op":"create", "id":"tmp:headset",
   *      "type":{"package":"http://www.eclipse.org/emf/CDO/examples/company/1.0.0","name":"Product"},
   *      "container":"category-id", "feature":"products"},
   *     {"op":"set", "object":"tmp:headset", "feature":"name", "value":"Headset"},
   *     {"op":"set", "object":"tmp:headset", "feature":"price", "value":79.95},
   *     {"op":"set", "object":"tmp:headset", "feature":"vat", "value":"vat15"},
   *     {"op":"detach", "object":"another-product-id"}
   *   ]
   * }
   * }</pre>
   *
   * The example removes a Product by detaching it. Include that Product's version and the version of its Category
   * containment owner in the precondition map. After success, use the result's {@code idMappings} to relate each
   * temporary ID to its assigned ID, then reload the graph to establish fresh versions. On HTTP 409, keep local edits,
   * tell the user that another commit changed an affected revision, and offer an explicit reload or discard.
   * <p>
   * A network failure or server error after submitting the request can leave its result unknown. Never resend that
   * batch: it may already have committed. Reload the affected resource and reconcile from the authoritative graph.
   * <p>
   * Large-object transfer
   * <p>
   * Upload binary bytes with {@code POST /repositories/{alias}/lobs/blob} and
   * {@code Content-Type: application/octet-stream}. Upload UTF-8 character data with
   * {@code POST /repositories/{alias}/lobs/clob} and {@code Content-Type: text/plain; charset=utf-8}. Both return
   * {@code 201} and the normal value shape, for example
   * {@code {"$lob":{"kind":"blob","id":"<native digest>","size":123}}}. The server calculates the digest and
   * size with the native CDO LOB store. BLOB size is bytes; CLOB size is Java characters (UTF-16 code units). CLOB HTTP
   * bytes are strict UTF-8, while the repository retains the native CDO character representation. Repeated identical
   * uploads in the same kind use the native content identity and are deduplicated.
   * <p>
   * Put the returned {@code $lob} value directly into a normal {@code create}, {@code set}, {@code add}, or
   * {@code remove} commit operation. The upload itself does not change model state. Staging is scoped to the REST
   * service instance, repository UUID, and authenticated CDO user. Anonymous requests share the repository's anonymous
   * staging identity. Default limits are 1 GiB per upload and 4 GiB of staged native content per identity; operators
   * can configure independent per-upload, per-identity staging, and service-wide storage limits through
   * {@code maxLobUploadBytes}, {@code maxStagedLobBytes}, and {@code maxLobStorageBytes}. The service-wide limit
   * accounts for upload temporaries, native staged content, and commit transfer files. A rejected or interrupted upload does not yield a usable
   * reference. Staging expires after 30 minutes, is removed on repository or service deactivation, and referenced staged
   * files are removed after the commit attempt whether it succeeds or fails. Native stores may retain physical LOB data
   * written before a model commit fails; the model revision itself remains atomically committed or rejected by CDO.
   * <p>
   * Download a value only through its owning object feature:
   * {@code GET /repositories/{alias}/objects/{objectId}/lobs/{feature}?branchPath=MAIN}. Add
   * {@code index=0} for a multi-valued LOB attribute. Select a historical branch point with {@code timestamp}; for an
   * exact object revision use {@code branchPath} and {@code version}. The endpoint checks access to that revision and reads
   * the actual feature value, so a digest alone never authorizes a download. BLOB responses are streamed as
   * {@code application/octet-stream}; CLOB responses are streamed as UTF-8 {@code text/plain}. The
   * {@code X-CDO-LOB-Size} header always reports the native size (bytes for BLOBs, characters for CLOBs); CLOB HTTP
   * {@code Content-Length} is omitted because UTF-8 byte length differs from native character count.
   * CDO's native CLOB store uses the JVM platform default charset for its internal character bytes. REST transcodes
   * strict UTF-8 request and response bodies to and from that native representation; repositories created on systems
   * with different default charsets may not have portable CLOB byte identity.
   * <p>
   * Object comparisons use the same {@code $lob} values and may generate ordinary commit documents for changed LOB
   * attributes. Apply the nested document with the existing commits endpoint. The comparison identifies the destination
   * revision as the readable source of the LOB; normal permission checks, staging ownership, and expected-version
   * preconditions still apply.
   * <p>
   * Compare whole repository states with
   * {@code GET /api/cdo/v1/repositories/{alias}/changesets?originBranchPath=MAIN&originTimestamp=HEAD&destinationBranchPath=review&destinationTimestamp=HEAD}.
   * Omit either timestamp to select that branch's current head. The response records the resolved branch and timestamp,
   * so a later request can refer to the same audited states. The direction is always origin to destination. Native CDO
   * change-set discovery supports linear and divergent branch histories. Auditing is required to resolve HEAD to a
   * stable timestamp and to select historical timestamps; branching is required when the selected branches differ.
   * <p>
   * When the destination contains a persistent object ID that is absent from the origin, the exported commit document
   * uses a {@code create} operation with {@code identitySource} metadata. This explicitly integrates an existing
   * identity from the same repository; the server verifies its source branch, timestamp, revision version, classifier,
   * and read permission before copying that revision into the target branch through the normal atomic CDO commit. An
   * ordinary {@code create} continues to require a batch-local {@code tmp:} ID. Do not edit an integrated ID or its
   * source metadata independently. The source revision supplies the object's initial feature values and references.
   * <p>
   * Submit the nested {@code changeDocument} to {@code POST /api/cdo/v1/repositories/{alias}/commits} on the origin
   * branch. It includes branch-aware expected versions for changed objects and dependencies; the commit endpoint
   * validates them again. A stale affected revision rejects the whole commit. You can inspect or selectively edit the
   * exported JSON, but any edited document is untrusted input and must still satisfy identity, dependency, permission,
   * and precondition checks. The endpoint returns no executable document when a dependency is unreadable, a change is
   * unsupported, or a resource limit is exceeded. The independent {@code maxAffectedObjects} setting defaults to 1,000
   * distinct IDs, while {@code maxOperations} limits generated or submitted operations. {@code maxCollectionLimit}
   * bounds one collection; {@code -1} disables only that limit. The request-scoped {@code maxProcessingWork}
   * budget defaults to 100,000 units. It charges REST revision lookup attempts, prepared collection values, containment
   * and dependency visits, authorization, preconditions, operations, and serialized entries before processing them where
   * the cost is known. The separate {@code maxCalculationResponseBytes} setting defaults to 16 MiB and bounds the
   * complete serialized successful comparison, change-set, merge, or conflict response, including metadata and any
   * embedded document; {@code -1} disables that byte cap. A generated commit document also fits within
   * {@code maxRequestBytes}, so it can be submitted unchanged. This request-body bound does not restrict pure conflict
   * responses. Small non-executable diagnostic responses remain deliverable even when their metadata exceeds the
   * configured response-byte cap. These settings are reported by {@code GET /api/cdo/v1/capabilities}. The independent
   * count, work, collection, operation, and byte limits accept {@code -1} to disable only their respective bounds. A limit returns a valid
   * non-executable result with a null {@code changeDocument}; common limitation codes include
   * {@code affected-object-limit}, {@code processing-work-limit}, {@code collection-limit}, {@code operation-limit}, and
   * {@code document-size-limit}, {@code calculation-response-size-limit}, and {@code conflict-response-size-limit}. The
   * work budget bounds REST-side processing; it does not guarantee a hard CPU-time bound on native comparison or merger
   * algorithms. Native affected-ID discovery through
   * {@code getMergeData2()} currently materializes
   * its candidate ID set and loads corresponding revisions before REST applies these limits. That native loading work
   * remains outside the REST budget and is not bounded by these settings.
   * <p>
   * A stale {@code expectedVersions} precondition returns HTTP 409 with {@code stale-revision}. Commit failures are
   * classified from structured native rollback reasons and namespace exceptions. Permission
   * failures return HTTP 403 with {@code write-access-denied}; duplicate resource paths or names return HTTP 409 with
   * {@code duplicate-resource}; native optimistic-locking and commit-conflict reasons, and resource namespace lock
   * contention, return HTTP 409 with {@code conflict}; validation failures return HTTP 400 with {@code invalid-commit};
   * other known rejections return HTTP 409 with {@code commit-rejected}; and an unknown rollback reason with an
   * associated failure returns HTTP 500 with {@code commit-failed}. A generic HTTP 409 does not establish an
   * optimistic revision conflict; only structured native conflict categories and namespace lock contention map to
   * {@code conflict}. Failure responses omit internal details. See the {@link RESTArchitecture REST Architecture}
   * reference for the endpoint error schemas.
   */
  public class CommittingChanges
  {
  }

  /**
   * Querying the Repository
   * <p>
   * The REST service delegates query execution to native CDO query facilities. The execution strategy depends on the
   * repository store and is an implementation detail.
   * <p>
   * Branch-point selection uses the same {@code branch} and {@code timestamp} query parameters as graph reads.
   * Results are native candidate IDs filtered by effective read permission before serialization; xrefs additionally
   * require readable source and internal target objects. Set {@code graph=true} to add one shared, bounded graph for
   * the returned roots. The response reports whether candidate or authorized-result limits may have truncated it.
   * Query execution has a finite candidate cap and timeout, and timed-out or interrupted native queries are cancelled.
   * No offset pagination or resumable cursor is provided.
   */
  public class QueryingTheRepository
  {
    /**
     * Resource Queries
     * <p>
     * Submit {@code POST /api/cdo/v1/repositories/{alias}/queries/resources} with a JSON body selecting the native
     * resource query. Resource queries accept {@code name}, {@code exactMatch}, and an optional folder {@code $ref}.
     * The endpoint searches resources in the selected branch point.
     */
    public class ResourceQueries
    {
    }

    /**
     * Instance Queries
     * <p>
     * Submit {@code POST /api/cdo/v1/repositories/{alias}/queries/instances} with a JSON body selecting the native
     * instance query. Identify an EClass by {@code namespaceURI} and {@code classifier}; set {@code exact=true} to
     * restrict matches to that exact type.
     */
    public class InstanceQueries
    {
    }

    /**
     * Cross-Reference Queries
     * <p>
     * Submit {@code POST /api/cdo/v1/repositories/{alias}/queries/xrefs} with a JSON body selecting the native
     * cross-reference query. Supply {@code targets} containing internal {@code $ref} IDs or external {@code $uri}
     * values; each target also supplies its logical {@code namespaceURI} and {@code classifier}. Optional
     * {@code sourceReferences} entries restrict results to logical EReferences identified by package namespace URI,
     * declaring classifier, and feature name. Native CDO delimiter characters in query identifiers are rejected.
     */
    public class CrossReferenceQueries
    {
    }
  }

  /**
   * Reading Commit History
   * <p>
   * Retrieve bounded persisted commit metadata with {@code GET /repositories/{alias}/commits?branchPath=MAIN&limit=100}.
   * The response is ordered newest first. Use {@code from} as an inclusive timestamp lower bound and {@code before}
   * as an exclusive upper bound. When another page exists, continue with the returned {@code nextBefore} value as the
   * next request's {@code before}; the exclusive boundary avoids repeating the last commit. Retrieve one entry with
   * {@code GET /repositories/{alias}/commits/{timestamp}}. Entries include native timestamps, branch identity, user,
   * comment, previous-commit, and merge-source metadata when the repository's commit-info manager makes them
   * available. Commit information is not a record of object changes and cannot by itself reconstruct a model state.
   * Auditing and the configured commit-info storage determine which history is available. The endpoint applies normal
   * repository authentication and authorization; user and comment fields must still be treated as potentially
   * sensitive metadata.
   */
  public class ReadingCommitHistory
  {
  }

  /**
   * Calculating and Applying Branch Merges
   * <p>
   * Calculate a merge with
   * {@code GET /repositories/{alias}/merges?sourceBranchPath=feature&targetBranchPath=MAIN}. Optional
   * {@code sourceTimestamp} and {@code targetTimestamp} parameters select audited timestamps; when omitted, the service
   * captures stable HEAD snapshots. The default {@code baseMode=common} preserves the earlier contract and selects the
   * common ancestor. An explicit shared base can be selected with {@code baseBranch} and a concrete numeric
   * {@code baseTimestamp}. Asymmetric mode likewise requires concrete numeric timestamps for both selected bases;
   * {@code HEAD} is not valid for an explicit base. Stateless resolution and application requests must repeat the exact
   * selected base coordinates from the inspection request.
   * {@code baseMode=auto} delegates merge-base selection to CDO's native automatic merge mechanism, which uses native
   * persisted merge history. {@code baseMode=asymmetric} accepts separate {@code targetBaseBranchPath}/
   * {@code targetBaseTimestamp} and {@code sourceBaseBranchPath}/{@code sourceBaseTimestamp} pairs. Responses report the
   * effective {@code targetBase}, {@code sourceBase}, and {@code resultBase}; these points need not be the same. The
   * legacy {@code base} field continues to report the nearest common ancestor, while those three fields identify the
   * bases actually used for the calculation.
   * CDO's {@code DefaultCDOMerger.PerFeature.ManyValued} merger preserves semantic many-valued list handling.
   * <p>
   * When native merging finds conflicts, the response has {@code executable:false}, a null {@code changeDocument}, and
   * a {@code conflicts} array. Each entry identifies the persistent object, native conflict kind, logical feature
   * identities, result/target/source-base values, and supported choices. Values use the normal REST representations for
   * references, LOBs, and collections. No partial document is returned while any conflict remains.
   * <p>
   * Recalculate with {@code POST /repositories/{alias}/merges} using the exact source, target, and base selection
   * from the inspection response and a JSON {@code resolutions} array. A changed-in-source-and-target choice includes
   * the object ID, feature identity ({@code package}, {@code class}, and {@code name}), and either
   * {@code SOURCE_OVER_TARGET} or {@code TARGET_OVER_SOURCE}. A detach-versus-change choice omits {@code feature} to
   * select the object-level outcome. The service recomputes from the selected branch points on every request; it keeps
   * no merge plan, session, or view between calls. A partial selection returns the conflicts still unresolved and no
   * document. Unknown, contradictory, stale, and inapplicable choices are rejected. Conflict feature values report
   * the result, target, and source base coordinates separately so choices are interpreted against the bases used by
   * the native merger.
   * <p>
   * Global resolution preferences configure native merger behavior for every conflict that the native merger can
   * resolve under that preference. Request choices override individual reported conflicts only. Semantic many-valued
   * merging keeps its occurrence, ordering, uniqueness, CLEAR, and UNSET policies; lists that merge successfully are
   * preserved with scalar conflict choices. The REST API does not accept arbitrary replacement values.
   * <p>
   * A conflict-free result includes the selected source, target, and effective merge bases. Its nested
   * {@code changeDocument} is normalized against the target snapshot and includes target-relative expected versions.
   * Submitting that document unchanged to {@code POST /repositories/{alias}/commits?branchPath=MAIN} applies it as an
   * ordinary commit and does not record native merge history. The commit endpoint also permits clients to inspect,
   * modify, or selectively apply exported merge documents; these commits never acquire merge-source semantics.
   * <p>
   * To perform a complete native merge, POST the source, target, and base selection plus the JSON resolution body back
   * to {@code /repositories/{alias}/merges?apply=true}. The server recalculates the authoritative result, validates
   * every supplied resolution against its current conflict set, checks that the selected target is still the branch
   * head before opening its commit transaction, and sends the generated complete document through the normal graph
   * writer. The exact source branch point is stored as native {@code mergeSource} in the same commit context as the
   * model changes. Native commit-info APIs and
   * REST commit history expose this metadata, enabling later automatic native remerge. Inspection, conflict
   * recalculation, ordinary commits, incomplete results, unresolved conflicts, and empty merges do not write merge
   * history. An empty native merge is a no-op, so it creates no commit.
   * <p>
   * The commit path validates target-relative preconditions and native optimistic concurrency for revisions written
   * by the commit. The REST head check can reject a target that is already stale before its transaction opens. It is
   * not an atomic branch-head precondition: a concurrent commit can advance the branch after that check, and changes
   * to revisions omitted from the merge document are not covered by native object-version validation. Source objects
   * that are new to the target retain their persistent CDO IDs through
   * checked {@code identitySource} metadata. Source, target, selected bases, and on-demand dependencies are authorized
   * at their branch-point contexts.
   * <p>
   * Explicit bases define which source and target changes participate in that application. Native merge history
   * records the selected source endpoint, not the selected source base. Therefore, if an explicit source base skips
   * earlier source commits, a later automatic native or REST remerge treats the whole source history through the
   * recorded endpoint as integrated and does not recover those skipped changes. Callers must select bases consistent
   * with the history they intend to mark integrated. This is native CDO merge-source behavior and applies equally to
   * explicit-base native merges.
   * <p>
   * With {@code apply=true}, HTTP 200 contains a commit result only when the merge produces a complete non-empty
   * change set. Unresolved conflicts, incomplete calculations, and empty merges return HTTP 200 with a merge result
   * whose {@code executable} field is false and no commit is made. A stale target detected before commit returns HTTP
   * 409; an authorization failure returns HTTP 403. The current head check does not guarantee rejection of a commit
   * that races after the check.
   * <p>
   * Unexpected merge-calculation failures return HTTP 500 with {@code internal-error}. This includes a native
   * asymmetric many-valued ordering cycle; the REST layer has no reliable discriminator for that native exception.
   * Unexpected failures during {@code apply=true} commit processing return HTTP 500 with {@code commit-failed}.
   * These error categories remain distinct: calculation failures use {@code internal-error}, while the commit
   * classifier uses structured rollback reasons and does not infer optimistic conflicts from arbitrary failures. See
   * the {@link RESTArchitecture REST Architecture} reference for the error schemas and commit mapping.
   * <p>
   * For example, inspect conflicts, then recalculate and atomically apply the complete merge:
   * <pre>{@code
   * GET /api/cdo/v1/repositories/company/merges?sourceBranchPath=feature&targetBranchPath=MAIN
   *
   * POST /api/cdo/v1/repositories/company/merges?sourceBranchPath=feature&sourceTimestamp=...&targetBranchPath=MAIN&targetTimestamp=...&baseMode=auto&apply=true
   * {"resolutions":[{"object":"L42","feature":{"package":"urn:example:model","class":"Customer","name":"name"},"choice":"SOURCE_OVER_TARGET"}]}
   * }</pre>
   */
  public class CalculatingAndApplyingBranchMerges
  {
  }

  /**
   * Reading and Comparing Object Revisions
   * <p>
   * Object history is available when repository auditing is enabled. Request a bounded page with
   * {@code GET /repositories/{alias}/objects/{objectId}/history?branchPath=MAIN&limit=50}. The response entries identify
   * the persistent object, its revision branch and version, the revision timestamp, and the time at which that revision
   * was superseded when known. Results are newest first and branch history includes revisions inherited from the
   * branch's ancestors. The response omits an exact total so each page can follow native base-revision links without
   * loading the full object history. Pass the returned {@code nextCursor} as {@code cursor} to continue; the cursor
   * points after the final revision in the preceding page. A bounded fallback locates detached revisions when a native
   * detached marker is not available; if that lookup exceeds its limit, the endpoint returns HTTP 413 instead of
   * presenting an incomplete history.
   * <p>
   * Each history entry contains the object's canonical revision identity, including its branch point and version. This
   * navigation context is different from reading an object at a repository snapshot, where the request selects a
   * repository-wide branch point.
   * <p>
   * Compare two revisions using
   * {@code GET /repositories/{alias}/objects/{objectId}/compare?originBranchPath=MAIN&originVersion=1&destinationBranchPath=MAIN&destinationVersion=2}.
   * The returned operations are directed from origin to destination. They are nested in {@code changeDocument}, which
   * has the exact {@code expectedVersions} and {@code operations} shape accepted by
   * {@code POST /repositories/{alias}/commits}. Submit that nested object unchanged. Apply it to a branch whose
   * current state matches the origin revision; the commit endpoint checks the supplied object versions and applies the
   * batch through its atomic native commit path. A comparison reports {@code executable:false} with limitations when a
   * required related object is absent from the origin state, a resource-root change needs operations the commit model
   * cannot express, a large-object write is needed, or a processing limit is reached. Origin, destination, and their
   * reference dependencies are authorized at their own branch points.
   * <p>
   * For example, after selecting or creating a branch at the origin revision's timestamp, submit the returned
   * {@code changeDocument} without rebuilding its contents:
   * <pre>{@code
   * GET /repositories/company/objects/123/compare?originBranchPath=MAIN&originVersion=1&destinationBranchPath=MAIN&destinationVersion=2
   *
   * POST /repositories/company/commits?branchPath=review
   * {"expectedVersions":{"123":{"branch":"MAIN","version":1}},
   *  "operations":[{"op":"set","object":"123","feature":"name","value":"Revised"}]}
   * }</pre>
   * The document above illustrates the shape only; clients submit the actual nested document returned by the comparison.
   */
  public class ReadingAndComparingObjectRevisions
  {
  }

  /**
   * Authentication and Permissions
   * <p>
   * When the server has an authenticator configured, send its bearer token in the {@code Authorization} header:
   * <pre>{@code
   * const response = await fetch(url, {
   *   headers: { Accept: "application/json", Authorization: `Bearer ${token}` }
   * });
   * }</pre>
   * Keep the token in memory for the active page session. Do not put it in a URL, activity log, persistent browser
   * storage, or diagnostic output. A 401 means authentication did not succeed; a 403 means the authenticated caller
   * lacks permission. Treat permission metadata as a hint for the interface, not as authorization: the server checks
   * every read and commit. A graph may omit inaccessible features or objects. Display only fields that were actually
   * returned, and avoid interpreting an omitted field as a writable empty value.
   * A caller with only partial read access might receive an object such as
   * {@code {"$id":"...", "$type":{"package":"...","name":"Product"}, "$features":{"name":"Keyboard"}, "$meta":{"permission":"READ"}}}.
   * Do not fill omitted price or VAT values with defaults and later submit them as if the caller had read the stored
   * values. If an endpoint returns 404 with the REST service's {@code unknown-resource} code, that is a missing
   * resource; 401 and 403 are authentication and authorization outcomes, not evidence that the resource is missing.
   * <p>
   * The editor requests version and permission metadata and disables controls unless the loaded object reports
   * {@code WRITE}. New objects are editable locally because they do not have server permission metadata yet. A newly
   * created child also requires write permission on its existing containment owner. The commit remains subject to
   * server-side authorization even when the editor enables a control.
   */
  public class AuthenticationAndAuthorization
  {
  }

  /**
   * Building a Web Editor
   * <p>
   * A robust editor keeps three related values: the current local graph, the last successfully loaded baseline, and
   * the connection context that produced that baseline. The context includes service URL, repository alias, resource
   * path, and authentication identity. Only compare or commit edits when the current settings still match the loaded
   * context; changing the token or resource means the existing graph is no longer evidence about the selected target.
   * Keep a version with each persistent object. Build operations by comparing local state with the baseline, and send
   * expected versions only for changed persistent objects and affected containment owners. New local objects receive
   * temporary commit IDs and no version precondition.
   * <p>
   * Serialize load, commit, and reload actions. While an action is active, show a busy state and disable duplicate
   * submissions and conflicting edits. On a conflict, preserve the user's edits and explain that the stored object
   * has changed; allow a deliberate reload or discard. Do not silently retry or merge a conflicting batch.
   * <p>
   * After a commit request loses its response, enter a recovery state that prevents another commit and blocks changes
   * to the affected service, repository, resource, and credentials. Only a successful reload of that same context
   * clears the state. If the commit response succeeds but the subsequent refresh fails, apply the same safeguard:
   * the write is known to have succeeded, but the client has not established a new baseline. A failed reload never
   * clears recovery. This rule prevents duplicate writes and keeps subsequent edits tied to a known graph.
   * <p>
   * The Company editor's local state follows this simple shape:
   * <pre>{@code
   * const state = {
   *   graph: null,             // Current values, including unsaved edits
   *   baseline: null,          // Last graph loaded successfully from the server
   *   loadedContext: null,     // Service, repository, resource, and token identity
   *   dirty: false,
   *   busy: false,
   *   recovery: null           // Set until the affected context reloads successfully
   * };
   * }</pre>
   * To prepare a write, compare each persistent object's current features with its baseline copy. Assign a
   * {@code tmp:...} ID to each newly created local object, then emit its create operation before operations that
   * populate it. Add the baseline version for each changed persistent object, each persistent containment owner
   * changed by the operation, and each persistent member of a detached containment subtree. Do not send versions for
   * temporary objects or unrelated unchanged objects. This is why the editor constructs the operation list from the
   * current graph and the original baseline together.
   * <p>
   * The activity log records method, URL, request body, status, duration, and response. Its request helper never
   * records the bearer token or authorization header. It also bounds the in-memory log so a long editing session does
   * not grow the page indefinitely.
   * <p>
   * The editor serializes the operation list and its preconditions in one request. After a successful response it
   * reads the authoritative graph again; the ID map is useful to correlate newly created objects, but the refreshed
   * graph supplies the next baseline and versions:
   * <pre>{@code
   * const { operations, expectedVersions } = createCommitOperations(state.graph, state.baseline);
   * try {
   *   const result = await request(context, "POST", `${repositoryURL(context)}/commits`, {
   *     expectedVersions,
   *     operations
   *   });
   *   const assignedIDs = result.idMappings || {};
   *   state.recovery = { context, message: "Reload before editing again." };
   *   const graph = await readGraph(context, false);
   *   applyLoadedGraph(context, graph);
   * } catch (error) {
   *   if (error.status === undefined || error.status >= 500) {
   *     requireRecovery(context, "Commit outcome is unknown. Reload; do not retry.");
   *   }
   * }
   * }</pre>
   * A production handler also distinguishes a 409 conflict and other definite client errors so it can preserve local
   * edits and explain the response. A lost response or server failure after submission is different: keep the recovery
   * lock, do not resend the operation list, and clear the lock only after a successful reload of the same context.
   * <p>
   * Use {@code textContent} for model values and errors, and construct DOM nodes instead of interpolating user data
   * into HTML. Keep request activity useful but bounded, and never record the authorization header or token. The
   * The Company example reads the resource and then completes every Company category, nested category, and Product
   * collection before enabling edits. It follows truncation offsets, assembles each list by absolute index, and preserves
   * duplicates. Every fetched revision must retain consistent branch, version, and permission metadata; a missing range,
   * unreadable object, or changed revision prevents the partial graph from becoming the editing baseline. The example
   * uses plain HTML, CSS, and readable JavaScript with no client framework or package installation.
   */
  public class BuildingAWebEditor
  {
  }

  /**
   * The Company Example and Further Reading
   * <p>
   * Open the Company page, add a Category and Products, and inspect its REST Activity Log. Save the same repository in
   * two tabs. Commit an edit in the first tab, then submit an edit to the same persistent object from the second. Its
   * stale version should produce a conflict while preserving the second tab's local edits. Reload that tab to inspect
   * the committed state. This demonstrates optimistic concurrency without a special test server.
   * <p>
   * The native {@code RemoteClient} in the same configured example connects to the same repository and resource, so
   * it can inspect browser-created data using the ordinary CDO API. The canonical static assets are under
   * {@code web/company}. REST request handling is implemented by {@code RestDispatcher}; commit operations are
   * applied by {@code RevisionGraphWriter}. Both are under {@code plugins/org.eclipse.emf.cdo.server.rest/src}.
   * The configured server example is under {@code releng/org.eclipse.emf.cdo.releng/central/examples/configured-server};
   * the editor assets are in {@code web/company}. Its JavaScript uses Fetch and the DOM directly, so it can be adapted by changing
   * the model type and package URI, feature rendering, graph traversal, and operation builder while retaining the
   * baseline, context, permission, and recovery rules.
   */
  public class ExampleAndFurtherReading
  {
  }
}
