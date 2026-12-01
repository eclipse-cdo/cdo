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
package org.eclipse.emf.cdo.server.rest;

import org.eclipse.emf.cdo.server.IRepository;
import org.eclipse.emf.cdo.server.IRepositoryProvider;
import org.eclipse.emf.cdo.server.internal.rest.RestDispatcher;
import org.eclipse.emf.cdo.server.internal.rest.bundle.OM;
import org.eclipse.emf.cdo.spi.server.MapRepositoryProvider;

import org.eclipse.net4j.util.lifecycle.Lifecycle;
import org.eclipse.net4j.util.lifecycle.LifecycleUtil;

import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * The embeddable entry point for the versioned CDO graph REST API. It dispatches transport-neutral requests through an
 * {@link IRepositoryProvider}, which explicitly controls the repository names and aliases exposed to REST callers.
 * The service does not authenticate HTTP callers or enforce CDO authorization; operators are responsible for suitable
 * network and HTTP access protection.
 * <p>
 * Activation makes REST requests available, starts transports added with {@link #addTransport(CDORestTransport)}, and
 * creates long-lived internal repository contexts as repositories are first requested. Requests through a
 * customer-owned transport require an activated service; activate the service without adding an owned transport, then
 * call {@link #service(CDORestRequest, CDORestResponse)} for each request.
 *
 * @author Eike Stepper
 */
public final class CDORestService extends Lifecycle
{
  private static final Pattern REPOSITORY_NAME = Pattern.compile("[A-Za-z0-9._-]{1,128}");

  private final List<CDORestTransport> transports = new ArrayList<>();

  private final RestDispatcher dispatcher;

  /**
   * Creates a REST service for an explicit alias-to-repository mapping. The mapping is copied at construction time, and
   * subsequent changes to the caller's map cannot alter repository exposure. The service uses the effective defaults
   * from a new {@link CDORestConfiguration}.
   *
   * @param repositories REST-visible names mapped to active CDO repositories; names must contain only letters,
   *          digits, dots, underscores, and hyphens
   * @throws IllegalArgumentException if a repository name is not a valid route segment
   * @throws NullPointerException if the map, a name, or a repository is {@code null}
   */
  public CDORestService(Map<String, IRepository> repositories)
  {
    this(new MapRepositoryProvider(repositories));
  }

  /**
   * Creates a REST service that resolves repository routes through the supplied provider. An enumerable provider may
   * expose one or more aliases through the repository listing endpoint. A provider that does not implement name
   * enumeration can still resolve direct repository routes, but the listing endpoint reports that enumeration is
   * unsupported. Dynamic providers are consulted for each request and must make their lookup operations safe for
   * concurrent calls. The service uses the effective defaults from a new {@link CDORestConfiguration}.
   *
   * @param repositoryProvider the provider used for direct repository lookup and optional name enumeration
   * @throws IllegalArgumentException if an initially enumerated name is not a valid REST route segment
   * @throws NullPointerException if the provider is {@code null}
   */
  public CDORestService(IRepositoryProvider repositoryProvider)
  {
    this(repositoryProvider, new CDORestConfiguration());
  }

  /**
   * Creates a REST service with an explicit configuration. The service copies it during construction, so later changes
   * to the supplied instance do not affect the service.
   *
   * @param repositoryProvider the provider used for direct repository lookup and optional name enumeration
   * @param configuration the configuration to copy for this service
   * @throws IllegalArgumentException if an initially enumerated name is not a valid REST route segment
   * @throws NullPointerException if the provider or configuration is {@code null}
   */
  public CDORestService(IRepositoryProvider repositoryProvider, CDORestConfiguration configuration)
  {
    IRepositoryProvider checkedProvider = Objects.requireNonNull(repositoryProvider, "repositoryProvider"); //$NON-NLS-1$
    CDORestConfiguration checkedConfiguration = Objects.requireNonNull(configuration, "configuration"); //$NON-NLS-1$
    validateEnumeratedNames(checkedProvider);
    dispatcher = new RestDispatcher(checkedProvider, checkedConfiguration);
  }

  /**
   * Creates a REST service for an explicit alias-to-repository mapping with the supplied configuration. The mapping is
   * copied at construction time, and later changes to the caller's map cannot alter repository exposure.
   *
   * @param repositories REST-visible names mapped to CDO repositories
   * @param configuration the configuration to copy for this service
   * @throws IllegalArgumentException if a repository name is not a valid route segment
   * @throws NullPointerException if the map, configuration, a name, or a repository is {@code null}
   */
  public CDORestService(Map<String, IRepository> repositories, CDORestConfiguration configuration)
  {
    this(new MapRepositoryProvider(repositories), configuration);
  }

  /**
   * Returns the repository provider used for REST lookup and optional name enumeration.
   *
   * @return the configured repository provider
   */
  public IRepositoryProvider getRepositoryProvider()
  {
    return dispatcher.getRepositoryProvider();
  }

  /**
   * Adds a transport that follows this service's lifecycle. Configure it before activating the service; the service
   * starts and stops every added transport.
   *
   * @param transport the transport to start and stop with this service
   * @throws IllegalStateException if this service has already been activated
   * @throws NullPointerException if the transport is {@code null}
   */
  public void addTransport(CDORestTransport transport)
  {
    checkInactive();
    Objects.requireNonNull(transport, "transport");

    if (transports.contains(transport))
    {
      throw new IllegalArgumentException("The transport was already added");
    }

    transport.setRestService(this);
    transports.add(transport);
  }

  /**
   * Handles one request synchronously. JSON responses are streamed to the supplied output stream. If the transport has
   * already committed a response when serialization fails, the exception is propagated and no second document is
   * appended. The request and response streams remain owned by the surrounding HTTP adapter.
   *
   * @param request the normalized request relative to the configured mount point
   * @param response the transport response adapter
   * @throws IOException if request parsing or response streaming fails
   */
  public void service(CDORestRequest request, CDORestResponse response) throws IOException
  {
    Objects.requireNonNull(request, "request");
    Objects.requireNonNull(response, "response");

    response.setHeader("Cache-Control", "no-store");
    response.setHeader("X-CDO-REST-Version", RestDispatcher.API_VERSION);

    TrackingResponse trackedResponse = new TrackingResponse(response);

    try
    {
      dispatcher.service(request, trackedResponse);
    }
    catch (CDORestException ex)
    {
      if (trackedResponse.hasWrittenBody() || response.isCommitted())
      {
        throw new IOException("CDO REST failed after the response was committed", ex);
      }

      if (ex instanceof CDORestAuthenticationException)
      {
        String challenge = ((CDORestAuthenticationException)ex).getChallenge();
        if (challenge != null)
        {
          response.setHeader("WWW-Authenticate", challenge);
        }
      }

      RestDispatcher.writeProblem(trackedResponse, ex.getStatus(), ex.getCode(), ex.getMessage());
    }
    catch (IOException ex)
    {
      throw ex;
    }
    catch (RuntimeException ex)
    {
      OM.LOG.error("CDO REST request failed", ex);

      if (trackedResponse.hasWrittenBody() || response.isCommitted())
      {
        throw new IOException("CDO REST failed after the response was committed", ex);
      }

      RestDispatcher.writeProblem(trackedResponse, 500, "internal-error", "The REST request could not be completed.");
    }
  }

  @Override
  protected void doActivate() throws Exception
  {
    dispatcher.activate();
    int activated = 0;

    try
    {
      for (CDORestTransport transport : transports)
      {
        LifecycleUtil.activate(transport);
        ++activated;
      }
    }
    catch (Exception | Error ex)
    {
      for (int i = activated; i >= 0; --i)
      {
        Exception failure = LifecycleUtil.deactivate(transports.get(i));
        if (failure != null)
        {
          ex.addSuppressed(failure);
        }
      }

      dispatcher.deactivate();
      throw ex;
    }
  }

  @Override
  protected void doDeactivate() throws Exception
  {
    Exception failure = null;

    for (int i = transports.size() - 1; i >= 0; --i)
    {
      Exception transportFailure = LifecycleUtil.deactivate(transports.get(i));
      if (transportFailure != null)
      {
        if (failure == null)
        {
          failure = transportFailure;
        }
        else
        {
          failure.addSuppressed(transportFailure);
        }
      }
    }

    dispatcher.deactivate();

    if (failure != null)
    {
      throw failure;
    }
  }

  private static void validateEnumeratedNames(IRepositoryProvider repositoryProvider)
  {
    try
    {
      for (String name : repositoryProvider.getRepositoryNames())
      {
        Objects.requireNonNull(name, "repository name"); //$NON-NLS-1$

        if (!REPOSITORY_NAME.matcher(name).matches())
        {
          throw new IllegalArgumentException("Invalid REST repository name: " + name);
        }
      }
    }
    catch (UnsupportedOperationException ex)
    {
      // Direct lookup remains useful for providers that intentionally cannot enumerate their names.
    }
  }

  /**
   * Tracks body writes because a servlet container may buffer bytes before its committed flag becomes true.
   *
   * @author Eike Stepper
   */
  private static final class TrackingResponse implements CDORestResponse
  {
    private final CDORestResponse delegate;

    private final TrackingOutputStream output = new TrackingOutputStream();

    public TrackingResponse(CDORestResponse delegate)
    {
      this.delegate = delegate;
    }

    @Override
    public void setStatus(int status)
    {
      delegate.setStatus(status);
    }

    @Override
    public void setHeader(String name, String value)
    {
      delegate.setHeader(name, value);
    }

    @Override
    public OutputStream getOutputStream() throws IOException
    {
      output.setDelegate(delegate.getOutputStream());
      return output;
    }

    @Override
    public boolean isCommitted()
    {
      return delegate.isCommitted();
    }

    private boolean hasWrittenBody()
    {
      return output.hasWrittenBody();
    }

    /**
     * Tracks successful writes without taking ownership of the transport stream.
     *
     * @author Eike Stepper
     */
    private final class TrackingOutputStream extends OutputStream
    {
      private OutputStream delegate;

      private boolean hasWrittenBody;

      public TrackingOutputStream()
      {
      }

      @Override
      public void write(int value) throws IOException
      {
        hasWrittenBody = true;
        delegate.write(value);
      }

      @Override
      public void write(byte[] bytes, int offset, int length) throws IOException
      {
        hasWrittenBody |= length > 0;
        delegate.write(bytes, offset, length);
      }

      @Override
      public void flush() throws IOException
      {
        delegate.flush();
      }

      private void setDelegate(OutputStream delegate)
      {
        this.delegate = delegate;
      }

      private boolean hasWrittenBody()
      {
        return hasWrittenBody;
      }
    }
  }
}
