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
package org.eclipse.emf.cdo.server.rest.jetty;

import org.eclipse.emf.cdo.server.rest.CDORestService;
import org.eclipse.emf.cdo.server.rest.CDORestTransport;

import org.eclipse.net4j.util.factory.AnnotationFactory.InjectAttribute;
import org.eclipse.net4j.util.factory.AnnotationFactory.InjectElement;
import org.eclipse.net4j.util.lifecycle.Lifecycle;

import org.eclipse.jetty.http.HttpVersion;
import org.eclipse.jetty.http.UriCompliance;
import org.eclipse.jetty.server.Handler;
import org.eclipse.jetty.server.HttpConfiguration;
import org.eclipse.jetty.server.HttpConnectionFactory;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.server.SslConnectionFactory;
import org.eclipse.jetty.server.handler.ContextHandler;
import org.eclipse.jetty.server.handler.ContextHandlerCollection;
import org.eclipse.jetty.server.handler.ResourceHandler;
import org.eclipse.jetty.util.resource.Resource;
import org.eclipse.jetty.util.resource.ResourceFactory;
import org.eclipse.jetty.util.ssl.SslContextFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Owns an optional standalone Jetty 12 listener for a CDO REST service. It creates a native Jetty Core handler tree
 * and never depends on a Servlet or Jetty EE implementation. Embedders that already own a Jetty server can instead
 * mount {@link CDORestJettyHandler} directly and retain ownership of their server lifecycle.
 *
 * <p>The listener binds to loopback by default. Operators choose the bind address and whether to enable TLS. TLS does
 * not provide CDO authentication or repository authorization. TLS uses the standard JSSE system properties
 * {@code javax.net.ssl.keyStore}, {@code javax.net.ssl.keyStorePassword}, and {@code javax.net.ssl.keyStoreType}.
 *
 * @author Eike Stepper
 */
public final class CDORestJettyServer extends Lifecycle implements CDORestTransport, AutoCloseable
{
  private final List<StaticResourceMapping> staticResources = new ArrayList<>();

  private CDORestService service;

  private String host = "127.0.0.1"; //$NON-NLS-1$

  private int port = 8080;

  private String contextPath = "/cdo"; //$NON-NLS-1$

  private boolean tlsEnabled;

  private volatile Server server;

  private volatile ServerConnector connector;

  /**
   * Creates a server with the default loopback address, port, and mount path. Factory attributes or setter calls can
   * further configure the server before activation.
   */
  public CDORestJettyServer()
  {
  }

  /**
   * Creates a configured Jetty listener. The server does not start until {@link #start()} is called.
   *
   * @param service the shared REST service
   * @param host the interface address to bind, preferably {@code 127.0.0.1}
   * @param port the TCP port to bind, or zero to request an available port
   * @param contextPath the customer-visible mount path, such as {@code /cdo}
   * @param tlsEnabled whether the connector uses the configured JSSE key store
   * @throws IllegalArgumentException if the port or mount path is invalid
   * @throws NullPointerException if a required argument is {@code null}
   */
  public CDORestJettyServer(CDORestService service, String host, int port, String contextPath, boolean tlsEnabled)
  {
    setRestService(service);
    setHost(host);
    setPort(port);
    setContextPath(contextPath);
    setTLSEnabled(tlsEnabled);
  }

  @Override
  public void setRestService(CDORestService service)
  {
    checkInactive();
    this.service = Objects.requireNonNull(service, "service");
  }

  /**
   * Sets the network interface address before the listener is activated.
   *
   * @param host the non-blank address to bind
   * @throws IllegalArgumentException if the host is blank
   */
  @InjectAttribute(name = "host", defaultValue = "127.0.0.1")
  public void setHost(String host)
  {
    checkInactive();

    String address = Objects.requireNonNull(host, "host");
    if (address.isBlank())
    {
      throw new IllegalArgumentException("The host address must not be blank");
    }

    this.host = address;
  }

  /**
   * Sets the TCP port before the listener is activated. Zero requests an operating-system-assigned port.
   *
   * @param port the port to bind, between zero and 65535
   * @throws IllegalArgumentException if the port is outside the supported range
   */
  @InjectAttribute(name = "port", defaultValue = "8080")
  public void setPort(int port)
  {
    checkInactive();

    if (port < 0 || port > 65535)
    {
      throw new IllegalArgumentException("Port must be between 0 and 65535");
    }

    this.port = port;
  }

  /**
   * Sets the path handled by the owned Jetty context.
   *
   * @param contextPath an absolute path such as {@code /cdo}
   * @throws IllegalArgumentException if the path is invalid
   */
  @InjectAttribute(name = "path", defaultValue = "/cdo")
  public void setContextPath(String contextPath)
  {
    checkInactive();
    this.contextPath = normalizeContextPath(contextPath);
  }

  /**
   * Enables TLS for the owned listener using the configured JSSE key store.
   *
   * @param tlsEnabled whether TLS is enabled
   */
  @InjectAttribute(name = "tls", defaultValue = "false")
  public void setTLSEnabled(boolean tlsEnabled)
  {
    checkInactive();
    this.tlsEnabled = tlsEnabled;
  }

  /**
   * Adds a public static resource context before the listener is activated.
   *
   * @param mapping the context path and resource directory to expose
   */
  @InjectElement(name = "static", productGroup = StaticResourceMapping.PRODUCT_GROUP, defaultFactoryType = "mapping")
  public void addStaticResource(StaticResourceMapping mapping)
  {
    checkInactive();
    staticResources.add(Objects.requireNonNull(mapping, "mapping"));
  }

  /**
   * Starts the listener. This convenience method delegates to the component lifecycle.
   *
   * @throws Exception if Jetty cannot bind, initialize, or start
   * @throws IllegalStateException if the server has already been started
   */
  public void start() throws Exception
  {
    activate();
  }

  /**
   * Indicates whether the owned Jetty listener is currently running.
   *
   * @return {@code true} if Jetty has started and remains running
   */
  public synchronized boolean isStarted()
  {
    return server != null && server.isRunning();
  }

  /**
   * Returns the port assigned by the operating system after startup.
   *
   * @return the bound TCP port
   * @throws IllegalStateException if the server has not started
   */
  public synchronized int getLocalPort()
  {
    if (connector == null)
    {
      throw new IllegalStateException("The Jetty REST server has not started");
    }

    return connector.getLocalPort();
  }

  /**
   * Stops and destroys the owned listener. The shared REST service remains available to other transports.
   *
   * @throws Exception if Jetty reports a shutdown failure
   */
  @Override
  public void close() throws Exception
  {
    Exception failure = deactivate();
    if (failure != null)
    {
      throw failure;
    }
  }

  @Override
  protected void doActivate() throws Exception
  {
    super.doActivate();

    if (service == null)
    {
      throw new IllegalStateException("A REST service must be supplied before the Jetty transport is activated");
    }

    Server newServer = new Server();

    try
    {
      ContextHandler restContext = new ContextHandler(contextPath);
      restContext.setHandler(new CDORestJettyHandler(service));

      if (staticResources.isEmpty())
      {
        newServer.setHandler(restContext);
      }
      else
      {
        Set<String> paths = new HashSet<>();
        paths.add(contextPath);

        List<Handler> handlers = new ArrayList<>();
        handlers.add(restContext);

        for (StaticResourceMapping mapping : staticResources)
        {
          String staticPath = normalizeContextPath(mapping.getPath());
          if ("/".equals(staticPath) //$NON-NLS-1$
              || "/".equals(contextPath) //$NON-NLS-1$
              || !paths.add(staticPath) //
              || paths.stream().anyMatch(existing -> !existing.equals(staticPath) //
                  && (existing.startsWith(staticPath + "/") //$NON-NLS-1$
                      || staticPath.startsWith(existing + "/")))) //$NON-NLS-1$
          {
            throw new IllegalArgumentException("Duplicate or conflicting Jetty context path: " + staticPath);
          }

          Path resourcePath = Path.of(mapping.getResourceBase()).toAbsolutePath().normalize();
          if (!Files.isDirectory(resourcePath) || !Files.isReadable(resourcePath))
          {
            throw new IllegalArgumentException("Static resource base is not a readable directory: " + mapping.getResourceBase());
          }

          Resource base = ResourceFactory.of(newServer).newResource(resourcePath.toRealPath());

          ResourceHandler resourceHandler = new ResourceHandler();
          resourceHandler.setBaseResource(base);
          resourceHandler.setDirAllowed(false);
          resourceHandler.setWelcomeFiles("index.html");

          ContextHandler staticContext = new ContextHandler(staticPath);
          staticContext.setHandler(resourceHandler);
          handlers.add(staticContext);
        }

        ContextHandlerCollection contexts = new ContextHandlerCollection();
        contexts.setHandlers(handlers.toArray(Handler[]::new));
        newServer.setHandler(contexts);
      }

      ServerConnector newConnector = createConnector(newServer);
      newConnector.setHost(host);
      newConnector.setPort(port);
      newServer.addConnector(newConnector);
      newServer.start();

      server = newServer;
      connector = newConnector;
    }
    catch (Exception | Error ex)
    {
      try
      {
        newServer.stop();
      }
      catch (Exception stopFailure)
      {
        ex.addSuppressed(stopFailure);
      }

      try
      {
        newServer.destroy();
      }
      catch (Exception destroyFailure)
      {
        ex.addSuppressed(destroyFailure);
      }

      throw ex;
    }
  }

  @Override
  protected void doDeactivate() throws Exception
  {
    Server current = server;
    server = null;
    connector = null;

    if (current != null)
    {
      Exception failure = null;

      try
      {
        current.stop();
      }
      catch (Exception ex)
      {
        failure = ex;
      }

      try
      {
        current.destroy();
      }
      catch (Exception ex)
      {
        if (failure == null)
        {
          failure = ex;
        }
        else
        {
          failure.addSuppressed(ex);
        }
      }

      if (failure != null)
      {
        throw failure;
      }
    }
  }

  private ServerConnector createConnector(Server server)
  {
    HttpConfiguration http = new HttpConfiguration();
    http.setUriCompliance(UriCompliance.RFC3986);

    if (!tlsEnabled)
    {
      HttpConnectionFactory httpConnectionFactory = new HttpConnectionFactory(http);
      return new ServerConnector(server, httpConnectionFactory);
    }

    String keyStore = System.getProperty("javax.net.ssl.keyStore"); //$NON-NLS-1$
    String password = System.getProperty("javax.net.ssl.keyStorePassword"); //$NON-NLS-1$

    if (keyStore == null || keyStore.isBlank() || password == null)
    {
      throw new IllegalStateException("TLS requires javax.net.ssl.keyStore and javax.net.ssl.keyStorePassword");
    }

    SslContextFactory.Server ssl = new SslContextFactory.Server();
    ssl.setKeyStorePath(keyStore);
    ssl.setKeyStorePassword(password);
    ssl.setKeyStoreType(System.getProperty("javax.net.ssl.keyStoreType", "PKCS12")); //$NON-NLS-1$ //$NON-NLS-2$

    SslConnectionFactory sslConnectionFactory = new SslConnectionFactory(ssl, HttpVersion.HTTP_1_1.asString());
    HttpConnectionFactory httpConnectionFactory = new HttpConnectionFactory(http);
    return new ServerConnector(server, sslConnectionFactory, httpConnectionFactory);
  }

  private static String normalizeContextPath(String value)
  {
    String path = Objects.requireNonNull(value, "contextPath");
    if (path.isEmpty() || "/".equals(path)) //$NON-NLS-1$
    {
      return "/"; //$NON-NLS-1$
    }

    if (!path.startsWith("/") || path.contains("//") || path.contains("?") || path.contains("#")) //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$
    {
      throw new IllegalArgumentException("The context path must be an absolute URL path");
    }

    while (path.endsWith("/")) //$NON-NLS-1$
    {
      path = path.substring(0, path.length() - 1);
    }

    for (String segment : path.substring(1).split("/", -1)) //$NON-NLS-1$
    {
      if (segment.isEmpty() || ".".equals(segment) || "..".equals(segment)) //$NON-NLS-1$ //$NON-NLS-2$
      {
        throw new IllegalArgumentException("The context path contains an invalid segment");
      }
    }

    return path;
  }
}
