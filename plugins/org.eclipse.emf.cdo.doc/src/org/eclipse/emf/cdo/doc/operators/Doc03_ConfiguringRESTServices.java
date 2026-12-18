/*
 * Copyright (c) 2026 Eike Stepper (Loehne, Germany) and others.
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *    Eike Stepper - API and implementation
 */
package org.eclipse.emf.cdo.doc.operators;

/**
 * Configuring REST Services
 * <p>
 * CDO Graph REST exposes selected repositories as typed, revision-based object graphs over HTTP. The transport-neutral
 * service reads native CDO revisions and submits modifications through the ordinary repository commit path. Its REST
 * wire contract is version 1.0.0 at {@code /api/cdo/v1}. The REST wire version does not track CDO bundle or Maven
 * artifact versions.
 * <p>
 * This guide covers installation, repository exposure, transports, access protection, service limits, and discovery.
 * Implementation concepts and lifecycle are described in the
 * {@link org.eclipse.emf.cdo.doc.reference.rest.RESTArchitecture REST Architecture} article. The endpoint and schema
 * contract is available from the generated
 * {@link org.eclipse.emf.cdo.doc.reference.rest.RESTAPI REST API Reference} and from the service's static
 * OpenAPI document.
 * <p>
 * Application developers can follow the practical tutorial in
 * {@link org.eclipse.emf.cdo.doc.programmers.Doc30_DevelopingRESTApplications Developing REST Applications}.
 * <p>
 * <b>Table of Contents</b> {@toc}
 *
 * @author Eike Stepper
 */
public class Doc03_ConfiguringRESTServices
{
  /**
   * Installing and selecting REST components
   * <p>
   * The {@code org.eclipse.emf.cdo.server.rest} feature installs the REST core and its Jetty Core and Jakarta Servlet
   * adapters. Maven deployments use the same three artifacts: {@code org.eclipse.emf.cdo.server.rest} contains the
   * transport-neutral service, {@code org.eclipse.emf.cdo.server.rest.jetty} provides the native Jetty adapter, and
   * {@code org.eclipse.emf.cdo.server.rest.servlet.jakarta} integrates with a Jakarta Servlet container. Import the CDO
   * project-release BOM to obtain their Maven artifact versions. The REST wire version and OSGi bundle versions remain
   * independent coordinates.
   * <p>
   * Select the core with the adapter required by the deployment. The Jetty adapter does not require Jetty EE or a
   * Servlet API. The Jakarta Servlet adapter leaves its API to the host container. The REST core does not depend on
   * either adapter.
   * <p>
   * A programmatic embedding supplies an explicit {@code IRepositoryProvider}. Its aliases define which repositories
   * REST can expose. Applications can construct a {@code CDORestService}, optionally pass a mutable
   * {@code CDORestConfiguration}, activate the service, and call {@code service(CDORestRequest, CDORestResponse)}
   * from their own HTTP adapter. The service starts only transports added with
   * {@code addTransport(CDORestTransport)}; a customer-owned adapter retains ownership of its listener. Activate the
   * service before forwarding requests. See REST Architecture for repository-session and request-state management.
   *
   * @see Doc01_ConfiguringRepositories
   */
  public class Doc_Installation
  {
  }

  /**
   * Configuring repository exposure
   * <p>
   * Add a {@code rest} contribution inside each repository that should be exposed. The service name groups contributions
   * into one service and listener; the alias is the REST route name. Repositories without an explicit contribution are
   * not exposed through that service. Contributions to one service must use the same transport and limit settings. An
   * authenticator is configured separately for each repository alias. An alias without an authenticator remains
   * anonymous only when no CDO permission manager protects its repository; exposing a protected repository without an
   * authenticator is rejected.
   * {@link #restConfigurationXML() The following XML example} exposes two repository aliases through one loopback listener.
   * <p>
   * A repository provider may also be supplied programmatically. Enumerable providers make their configured aliases
   * available at {@code GET /api/cdo/v1/repositories}; lookup-only providers still support direct routes. The
   * {@code userIDRetentionTimeout} attribute controls permission-manager identity state in milliseconds: {@code -1}
   * retains it until the REST session is deactivated, {@code 0} releases it when the last concurrent request completes,
   * and a positive value releases it after that much inactivity. The default is {@code -1}; values below {@code -1}
   * are invalid.
   *
   * @see Doc01_ConfiguringRepositories
   */
  public class Doc_RepositoryExposure
  {
    /**
     * @snip xml cdo-server-rest.xml
     */
    public void restConfigurationXML()
    {
    }
  }

  /**
   * Serving explicitly configured static resources
   * <p>
   * The standalone Jetty transport can serve selected public files beside its REST context. Add one {@code static}
   * child for each directory; for example {@code <static path="/company" resourceBase="/opt/cdo/web/company"/>}.
   * An embedder can configure the same mapping before activation with
   * {@code server.addStaticResource(new StaticResourceMapping("/company", "/opt/cdo/web/company"))}.
   * The resource base is resolved as a filesystem path by the server process and must be an existing readable
   * directory. In the configured-server Maven example, {@code cdo.web.company.path} is forwarded to the server JVM
   * and defaults to the example's {@code web/company} directory, independently of Maven's invocation directory.
   * Multiple distinct non-nested paths are supported. The REST context and static paths must not collide. Static
   * resources use {@code index.html} as the welcome file, disable directory listings, and are served by Jetty's
   * resource handler with its MIME type mapping.
   * <p>
   * Static contexts share the listener's bind address, port, and TLS configuration, so the web application and REST
   * API can be same-origin. Static content is public: it does not use a repository authenticator and does not inherit
   * CDO object permissions. Expose only dedicated web directories; do not point a mapping at configuration, database,
   * credential, or general server directories. These mappings belong to the standalone Jetty adapter, not to the
   * transport-neutral Graph REST API. See {@link org.eclipse.emf.cdo.doc.programmers.Doc30_DevelopingRESTApplications
   * Developing REST Applications} for the Company editor tutorial.
   */
  public class Doc_StaticResources
  {
  }

  /**
   * Configuring service limits
   * <p>
   * A mutable {@code CDORestConfiguration} can be adjusted with its setters before it is passed to a service. The
   * service adopts a defensive copy, so later caller changes do not alter the running service. XML attributes on
   * {@code rest} override the effective system-property values. Defaults are read through
   * {@code OMPlatform.INSTANCE.getProperty(...)} once when {@code CDORestConfiguration} is initialized. Limits use
   * {@code -1} to disable them, and depth and offset limits may also be zero. The default collection limit may be
   * {@code -1} for an unbounded page; a finite maximum collection limit caps the effective default. Graph reads remain
   * subject to the maximum graph-values limit. The response from
   * {@code GET /api/cdo/v1/capabilities} reports the effective values in its nested {@code limits} object.
   * <p>
   * The system properties and fallback values are:
   * <ul>
   * <li>{@code org.eclipse.emf.cdo.server.rest.maxRequestBytes}: 1048576</li>
   * <li>{@code org.eclipse.emf.cdo.server.rest.maxOperations}: 1000</li>
   * <li>{@code org.eclipse.emf.cdo.server.rest.maxJsonDepth}: 32</li>
   * <li>{@code org.eclipse.emf.cdo.server.rest.maxPathLength}: 8192</li>
   * <li>{@code org.eclipse.emf.cdo.server.rest.maxQueryLength}: 16384</li>
   * <li>{@code org.eclipse.emf.cdo.server.rest.maxQueryParameters}: 32</li>
   * <li>{@code org.eclipse.emf.cdo.server.rest.maxContainmentDepth}: 16</li>
   * <li>{@code org.eclipse.emf.cdo.server.rest.maxReferenceDepth}: 8</li>
   * <li>{@code org.eclipse.emf.cdo.server.rest.defaultCollectionLimit}: 100</li>
   * <li>{@code org.eclipse.emf.cdo.server.rest.maxCollectionLimit}: 5000</li>
   * <li>{@code org.eclipse.emf.cdo.server.rest.maxCollectionOffset}: 1000000</li>
   * <li>{@code org.eclipse.emf.cdo.server.rest.maxGraphObjects}: 10000</li>
   * <li>{@code org.eclipse.emf.cdo.server.rest.maxGraphValues}: 100000</li>
   * <li>{@code org.eclipse.emf.cdo.server.rest.maxLobUploadBytes}: 1073741824</li>
   * <li>{@code org.eclipse.emf.cdo.server.rest.maxStagedLobBytes}: 4294967296</li>
   * <li>{@code org.eclipse.emf.cdo.server.rest.maxLobStorageBytes}: 17179869184</li>
   * <li>{@code org.eclipse.emf.cdo.server.rest.lobStagingTimeoutMillis}: 1800000</li>
   * <li>{@code org.eclipse.emf.cdo.server.rest.maxQueryCandidates}: 10000</li>
   * <li>{@code org.eclipse.emf.cdo.server.rest.maxQueryResults}: 1000</li>
   * <li>{@code org.eclipse.emf.cdo.server.rest.queryTimeoutMillis}: 30000</li>
   * <li>{@code org.eclipse.emf.cdo.server.rest.revisionReferenceChunk}: 64</li>
   * </ul>
   * Read requests default to containment depth one, non-containment reference depth zero, and a collection page of 100
   * values unless configured otherwise. The revision reference chunk controls partial collection loading and defaults
   * to 64.
   * XML attributes use the same setting names without the property prefix. Operation limits constrain the supplied HTTP
   * request and response traversal; they do not impose extra limits on the number of existing CDO objects or descendants
   * affected indirectly by an otherwise valid repository modification.
   *
   */
  public class Doc_ServiceLimits
  {
  }

  /**
   * Selecting transports and TLS
   * <p>
   * The native Jetty adapter owns its listener when configured as a REST transport. It binds to loopback by default,
   * accepts an explicit host and port, and can use TLS with the existing JSSE keystore configuration. TLS is an
   * operator choice independent of the bind address; a non-loopback HTTP listener can be used behind a protected
   * reverse proxy or network boundary. The Jakarta Servlet adapter is mounted by its host and uses the host's listener,
   * TLS, and lifecycle configuration.
   * <p>
   * The service supports repository-specific authentication. The built-in {@code bearer} authenticator checks each
   * request's bearer token against configured token mappings and maps it to an opaque CDO user ID. Configure token
   * values through trusted deployment properties or a secret store; REST does not issue, rotate, or refresh tokens.
   * Static bearer credentials must be sent only over TLS because anyone who can observe a token can replay it. JWT
   * validation is not built in; applications can integrate an external identity provider through a custom
   * {@code CDORestAuthenticator}. Such an implementation can be registered with an {@code AnnotationFactory} in the
   * {@code org.eclipse.emf.cdo.server.rest.authenticators} product group and selected by its factory type in XML.
   * <p>
   * Authentication maps a request credential or a trusted transport principal to a CDO user ID. Authorization is a
   * separate decision made by the repository's existing permission manager. The built-in {@code principal}
   * authenticator uses the exact name from {@code CDORestRequest.getPrincipal()}; the Jakarta Servlet adapter supplies
   * the host container's {@code HttpServletRequest.getUserPrincipal()}, while arbitrary identity headers are never
   * trusted. Use it only when the host transport actually supplies an authenticated principal.
   * <p>
   * The authenticator runs for every repository-specific request. Identity retention only reuses permission-manager
   * user information and caches; it does not cache successful authentication or extend credential validity. Reads
   * evaluate the effective permission at the selected branch point. A revision with permission {@code NONE} is still
   * returned with its object identity and type, but protected features and ordinary metadata are omitted; CDO resource
   * path features remain available for namespace navigation. The optional {@code metadata=permission} selection
   * reports the effective {@code NONE}, {@code READ}, or {@code WRITE} permission. Denied writes return HTTP 403 and
   * continue to use native CDO commit authorization. Missing or invalid credentials return HTTP 401 and may include
   * {@code WWW-Authenticate}. Public discovery and OpenAPI remain accessible.
   * <p>
   * Use the repository provider and XML contributions to limit which aliases are reachable. TLS protects transport
   * confidentiality and integrity; it does not decide which caller may access a CDO object.
   *
   * @see Doc04_ManagingSecurity
   */
  public class Doc_TransportAndAccessProtection
  {
  }

  /**
   * Discovering the API and understanding commit behavior
   * <p>
   * Clients can fetch discovery data from {@code /.well-known/cdo-rest}, effective limits from
   * {@code /api/cdo/v1/capabilities}, and the canonical OpenAPI 3.1 document from {@code /api/cdo/v1/openapi.json}. The
   * OpenAPI specification is served from the REST core bundle and the generated HTML reference is packaged by the CDO
   * documentation bundle.
   * <p>
   * Graph reads use a captured branch point for repositories with auditing. A reduced read remains HTTP 200 and omits
   * features the caller cannot read; it does not mutate the shared cached CDO revision. Clients can request effective
   * permission metadata with {@code metadata=permission}. Non-auditing repositories provide current
   * snapshot reads but cannot guarantee that separately loaded revisions all reflect the same instant during concurrent
   * commits. Historical reads require auditing. REST modification batches use ordinary CDO commit validation,
   * notifications, and optimistic conflict handling. Once the repository commit succeeds, a later HTTP response-stream
   * failure does not roll back that commit.
   *
   */
  public class Doc_DiscoveryAndTransactions
  {
  }
}
