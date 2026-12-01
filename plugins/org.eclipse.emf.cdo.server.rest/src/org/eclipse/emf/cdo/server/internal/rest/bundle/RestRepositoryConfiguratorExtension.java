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
package org.eclipse.emf.cdo.server.internal.rest.bundle;

import org.eclipse.emf.cdo.server.IRepository;
import org.eclipse.emf.cdo.server.rest.CDORestAuthenticator;
import org.eclipse.emf.cdo.server.rest.CDORestConfiguration;
import org.eclipse.emf.cdo.server.rest.CDORestRepositoryProvider;
import org.eclipse.emf.cdo.server.rest.CDORestService;
import org.eclipse.emf.cdo.server.rest.CDORestTransport;
import org.eclipse.emf.cdo.spi.server.InternalRepository;
import org.eclipse.emf.cdo.spi.server.RepositoryConfigurator.TreeExtension;

import org.eclipse.net4j.util.collection.Tree;
import org.eclipse.net4j.util.container.ContainerEventAdapter;
import org.eclipse.net4j.util.container.IContainer;
import org.eclipse.net4j.util.container.IManagedContainer;
import org.eclipse.net4j.util.factory.TreeFactory;
import org.eclipse.net4j.util.lifecycle.ILifecycle;
import org.eclipse.net4j.util.lifecycle.Lifecycle;
import org.eclipse.net4j.util.lifecycle.LifecycleEventAdapter;
import org.eclipse.net4j.util.lifecycle.LifecycleUtil;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Configures REST exposure as a repository tree extension. Named service registrations are stored in the managed
 * container, so repository configurations can contribute explicit aliases to one service without a global registry.
 * Transport implementations are discovered by product type and the REST core remains independent of concrete HTTP
 * adapters.
 *
 * @author Eike Stepper
 */
public final class RestRepositoryConfiguratorExtension extends TreeExtension
{
  private static final String SERVICE_PRODUCT_GROUP = "org.eclipse.emf.cdo.server.rest.services"; //$NON-NLS-1$

  private static final String SERVICE_FACTORY_TYPE = "shared"; //$NON-NLS-1$

  private static final Pattern NAME = Pattern.compile("[A-Za-z0-9._-]{1,128}"); //$NON-NLS-1$

  /**
   * Creates the factory product used by the CDO repository configurator.
   */
  public RestRepositoryConfiguratorExtension()
  {
  }

  @Override
  protected String configureRepository(InternalRepository repository, Tree config, Map<String, String> parameters, IManagedContainer container)
  {
    if (!parseBoolean(config.attribute("enabled"), true)) //$NON-NLS-1$
    {
      return "REST disabled"; //$NON-NLS-1$
    }

    String serviceName = config.attribute("service"); //$NON-NLS-1$
    if (serviceName == null || serviceName.isBlank())
    {
      serviceName = repository.getName();
    }

    String alias = config.attribute("alias"); //$NON-NLS-1$
    if (alias == null || alias.isBlank())
    {
      alias = repository.getName();
    }

    CDORestConfiguration configuration = new CDORestConfiguration(config);
    long userIDRetentionTimeout = parseUserIDRetentionTimeout(config);

    List<Tree> authenticatorConfigs = config.children("authenticator"); //$NON-NLS-1$
    if (authenticatorConfigs.size() > 1)
    {
      throw new IllegalArgumentException("A REST repository exposure can configure only one authenticator"); //$NON-NLS-1$
    }

    CDORestAuthenticator authenticator = null;
    if (!authenticatorConfigs.isEmpty())
    {
      Tree authenticatorConfig = authenticatorConfigs.get(0);
      String authenticatorType = authenticatorConfig.attribute("type"); //$NON-NLS-1$
      if (authenticatorType == null || authenticatorType.isBlank())
      {
        throw new IllegalArgumentException("A REST authenticator must specify its factory type"); //$NON-NLS-1$
      }

      authenticator = container.createElement(CDORestAuthenticator.PRODUCT_GROUP, authenticatorType, authenticatorConfig);
    }

    List<Tree> transportConfigs = config.children("transport"); //$NON-NLS-1$
    if (transportConfigs.isEmpty())
    {
      throw new IllegalArgumentException("An enabled REST configuration must name at least one transport");
    }

    RestServiceRegistration registration = RestServiceRegistration.acquire(container, serviceName, configuration, transportConfigs);

    try
    {
      registration.addRepository(repository, alias, authenticator, userIDRetentionTimeout);
    }
    catch (RuntimeException | Error ex)
    {
      registration.discardIfEmpty(ex);
      throw ex;
    }

    return "REST service '" + serviceName + "' exposes alias '" + alias + "'"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
  }

  private static boolean parseBoolean(String value, boolean defaultValue)
  {
    if (value == null || value.isBlank())
    {
      return defaultValue;
    }

    if ("true".equalsIgnoreCase(value)) //$NON-NLS-1$
    {
      return true;
    }

    if ("false".equalsIgnoreCase(value)) //$NON-NLS-1$
    {
      return false;
    }

    throw new IllegalArgumentException("Expected true or false, but got: " + value);
  }

  private static long parseUserIDRetentionTimeout(Tree config)
  {
    String value = config.attribute("userIDRetentionTimeout"); //$NON-NLS-1$
    if (value == null || value.isBlank())
    {
      return -1;
    }

    try
    {
      long timeout = Long.parseLong(value);
      if (timeout < -1)
      {
        throw new IllegalArgumentException("userIDRetentionTimeout must be -1, zero, or positive"); //$NON-NLS-1$
      }

      return timeout;
    }
    catch (NumberFormatException ex)
    {
      throw new IllegalArgumentException("userIDRetentionTimeout must be an integer number of milliseconds", ex); //$NON-NLS-1$
    }
  }

  /**
   * Coordinates repository contributions and the single service/transport lifecycle associated with a service name.
   * The managed container owns this registration; repository lifecycle events only add or remove active lookup entries,
   * while the shared service and its HTTP listener remain active until container shutdown, even when no repositories
   * are currently exposed.
   *
   * @author Eike Stepper
   */
  private static final class RestServiceRegistration extends Lifecycle
  {
    private final IManagedContainer container;

    private final String serviceName;

    private final List<String> transportSignature;

    private final CDORestConfiguration configuration;

    private final ConfiguredRepositoryProvider repositoryProvider = new ConfiguredRepositoryProvider();

    private final CDORestService service;

    private final Map<String, RepositoryExposure> exposures = new LinkedHashMap<>();

    private final ContainerEventAdapter<Object> containerListener = new ContainerEventAdapter<>()
    {
      @Override
      protected void onRemoved(IContainer<Object> source, Object element)
      {
        if (element instanceof IRepository)
        {
          repositoryRemoved((IRepository)element);
        }
      }
    };

    private boolean disposed;

    private boolean abortRequested;

    private boolean hasAcceptedRepository;

    public RestServiceRegistration(IManagedContainer container, String serviceName, CDORestConfiguration configuration, List<Tree> transportConfigs)
    {
      this.container = container;
      this.serviceName = serviceName;

      transportSignature = signature(transportConfigs);
      this.configuration = configuration;

      service = new CDORestService(repositoryProvider, configuration);

      try
      {
        for (Tree transportConfig : transportConfigs)
        {
          String type = transportConfig.attribute("type"); //$NON-NLS-1$
          CDORestTransport transport = container.createElement(CDORestTransport.PRODUCT_GROUP, type, transportConfig);
          service.addTransport(transport);
        }
      }
      catch (RuntimeException | Error ex)
      {
        Exception failure = LifecycleUtil.deactivate(service);
        if (failure != null)
        {
          ex.addSuppressed(failure);
        }

        throw ex;
      }
    }

    @Override
    protected void doActivate() throws Exception
    {
      container.addListener(containerListener);

      // Activate during configuration so transport failures propagate instead of being swallowed by a lifecycle event.
      LifecycleUtil.activate(service);
    }

    @Override
    protected void doDeactivate() throws Exception
    {
      dispose();
    }

    private void checkConfiguration(CDORestConfiguration configuration, List<String> signature)
    {
      if (!this.configuration.equals(configuration))
      {
        throw new IllegalArgumentException("Conflicting REST service configuration for service '" + serviceName + "'"); //$NON-NLS-1$ //$NON-NLS-2$
      }

      if (!transportSignature.equals(signature))
      {
        throw new IllegalArgumentException("Conflicting transport configuration for REST service '" + serviceName + "'"); //$NON-NLS-1$ //$NON-NLS-2$
      }
    }

    private synchronized void addRepository(IRepository repository, String alias, CDORestAuthenticator authenticator, long userIDRetentionTimeout)
    {
      if (disposed || abortRequested)
      {
        throw new IllegalStateException("REST service '" + serviceName + "' is no longer available"); //$NON-NLS-1$ //$NON-NLS-2$
      }

      if (!NAME.matcher(alias).matches())
      {
        throw new IllegalArgumentException("Invalid REST repository alias: " + alias);
      }

      if (exposures.containsKey(alias))
      {
        throw new IllegalArgumentException("REST repository alias '" + alias + "' is already configured for service '" + serviceName + "'"); //$NON-NLS-1$ //$NON-NLS-2$
      }

      for (RepositoryExposure exposure : exposures.values())
      {
        if (exposure.repository == repository)
        {
          throw new IllegalArgumentException("Repository '" + repository.getName() + "' is already configured for REST service '" + serviceName + "'"); //$NON-NLS-1$ //$NON-NLS-2$
        }
      }

      RepositoryExposure exposure = new RepositoryExposure(repository, alias, this, authenticator, userIDRetentionTimeout);
      exposures.put(alias, exposure);

      try
      {
        repository.addListener(exposure.listener);

        if (LifecycleUtil.isActive(repository))
        {
          activateRepository(exposure);
        }
      }
      catch (RuntimeException | Error ex)
      {
        deactivateRepository(exposure);
        exposures.remove(alias, exposure);
        repository.removeListener(exposure.listener);
        throw ex;
      }

      hasAcceptedRepository = true;
    }

    private synchronized void activateRepository(RepositoryExposure exposure)
    {
      if (disposed || exposures.get(exposure.alias) != exposure || exposure.active)
      {
        return;
      }

      validateRepositoryAuthentication(exposure);
      boolean authenticatorActivated = false;

      try
      {
        if (exposure.authenticator != null)
        {
          LifecycleUtil.activate(exposure.authenticator);
          authenticatorActivated = true;
        }

        repositoryProvider.expose(exposure.alias, exposure.repository, exposure.authenticator, exposure.userIDRetentionTimeout);
        exposure.active = true;
        exposure.authenticatorActive = authenticatorActivated;
      }
      catch (RuntimeException | Error ex)
      {
        if (authenticatorActivated)
        {
          Exception failure = LifecycleUtil.deactivate(exposure.authenticator);
          if (failure != null)
          {
            ex.addSuppressed(failure);
          }
        }

        throw ex;
      }
    }

    private synchronized void deactivateRepository(RepositoryExposure exposure)
    {
      if (exposures.get(exposure.alias) != exposure || !exposure.active)
      {
        return;
      }

      repositoryProvider.hide(exposure.alias, exposure.repository);
      exposure.active = false;

      if (exposure.authenticatorActive)
      {
        Exception failure = LifecycleUtil.deactivate(exposure.authenticator);
        exposure.authenticatorActive = false;

        if (failure != null)
        {
          OM.LOG.error("Failed to deactivate a REST authenticator", failure); //$NON-NLS-1$
        }
      }

      // The named registration owns the listener, so an empty active alias set does not stop it prematurely.
    }

    private static void validateRepositoryAuthentication(RepositoryExposure exposure)
    {
      if (exposure.authenticator == null && exposure.repository instanceof InternalRepository)
      {
        InternalRepository repository = (InternalRepository)exposure.repository;
        if (repository.getSessionManager().getPermissionManager() != null)
        {
          throw new IllegalArgumentException("A protected repository REST exposure requires an authenticator"); //$NON-NLS-1$
        }
      }
    }

    private synchronized void repositoryRemoved(IRepository repository)
    {
      for (RepositoryExposure exposure : new ArrayList<>(exposures.values()))
      {
        if (exposure.repository == repository)
        {
          deactivateRepository(exposure);
          repository.removeListener(exposure.listener);
          exposures.remove(exposure.alias);
        }
      }
    }

    private void discardIfEmpty(Throwable cause)
    {
      boolean discard;

      synchronized (this)
      {
        discard = !disposed && !abortRequested && !hasAcceptedRepository && exposures.isEmpty();
        if (discard)
        {
          abortRequested = true;
        }
      }

      if (discard)
      {
        // Deactivation takes the lifecycle lock and then enters dispose(), so it must happen outside this monitor.
        abort(cause);
      }
    }

    private void abort(Throwable cause)
    {
      synchronized (this)
      {
        if (disposed)
        {
          return;
        }

        abortRequested = true;
      }

      Exception failure;

      if (LifecycleUtil.isActive(this))
      {
        failure = LifecycleUtil.deactivate(this);
      }
      else
      {
        try
        {
          dispose();
          failure = null;
        }
        catch (Exception ex)
        {
          failure = ex;
        }
      }

      if (failure != null)
      {
        cause.addSuppressed(failure);
      }

      container.removeElement(SERVICE_PRODUCT_GROUP, SERVICE_FACTORY_TYPE, serviceName);
    }

    private void dispose() throws Exception
    {
      List<RepositoryExposure> removedExposures;

      synchronized (this)
      {
        if (disposed)
        {
          return;
        }

        disposed = true;
        removedExposures = new ArrayList<>(exposures.values());

        for (RepositoryExposure exposure : removedExposures)
        {
          repositoryProvider.hide(exposure.alias, exposure.repository);
          exposure.active = false;
        }

        exposures.clear();
      }

      container.removeListener(containerListener);

      for (RepositoryExposure exposure : removedExposures)
      {
        exposure.repository.removeListener(exposure.listener);

        if (exposure.authenticatorActive)
        {
          Exception authenticatorFailure = LifecycleUtil.deactivate(exposure.authenticator);
          exposure.authenticatorActive = false;

          if (authenticatorFailure != null)
          {
            OM.LOG.error("Failed to deactivate a REST authenticator", authenticatorFailure); //$NON-NLS-1$
          }
        }
      }

      // Owned lifecycle work runs outside the registration monitor to avoid callback lock cycles.
      Exception failure = LifecycleUtil.deactivate(service);
      if (failure != null)
      {
        throw failure;
      }
    }

    private static RestServiceRegistration acquire(IManagedContainer container, String serviceName, //
        CDORestConfiguration configuration, List<Tree> transportConfigs)
    {
      if (!NAME.matcher(serviceName).matches())
      {
        throw new IllegalArgumentException("Invalid REST service name: " + serviceName);
      }

      List<String> signature = signature(transportConfigs);

      synchronized (container)
      {
        RestServiceRegistration registration = find(container, serviceName);
        if (registration != null)
        {
          registration.checkConfiguration(configuration, signature);
          return registration;
        }

        registration = new RestServiceRegistration(container, serviceName, configuration, transportConfigs);
        container.putElement(SERVICE_PRODUCT_GROUP, SERVICE_FACTORY_TYPE, serviceName, registration);

        try
        {
          LifecycleUtil.activate(registration);
        }
        catch (RuntimeException | Error ex)
        {
          registration.abort(ex);
          throw ex;
        }

        return registration;
      }
    }

    private static RestServiceRegistration find(IManagedContainer container, String serviceName)
    {
      // getElement() creates a product on a miss, so inspect only the registrations already stored in the container.
      for (Object element : container.getElements(SERVICE_PRODUCT_GROUP, SERVICE_FACTORY_TYPE))
      {
        if (element instanceof RestServiceRegistration)
        {
          String[] key = container.getElementKey(element);
          if (key != null && serviceName.equals(key[2]))
          {
            return (RestServiceRegistration)element;
          }
        }
      }

      return null;
    }

    private static List<String> signature(List<Tree> transportConfigs)
    {
      List<String> result = new ArrayList<>();

      for (Tree transportConfig : transportConfigs)
      {
        String type = transportConfig.attribute("type"); //$NON-NLS-1$
        if (type == null || type.isBlank())
        {
          throw new IllegalArgumentException("A REST transport must specify its factory type");
        }

        result.add(type + "\n" + TreeFactory.createDescription(transportConfig)); //$NON-NLS-1$
      }

      return Collections.unmodifiableList(result);
    }

    /**
     * Tracks one repository's configured alias and its activation events.
     *
     * @author Eike Stepper
     */
    private static final class RepositoryExposure
    {
      private final IRepository repository;

      private final String alias;

      private final RestServiceRegistration registration;

      private final CDORestAuthenticator authenticator;

      private final long userIDRetentionTimeout;

      private final LifecycleEventAdapter listener;

      private boolean active;

      private boolean authenticatorActive;

      public RepositoryExposure(IRepository repository, String alias, RestServiceRegistration registration, CDORestAuthenticator authenticator,
          long userIDRetentionTimeout)
      {
        this.repository = repository;
        this.alias = alias;
        this.registration = registration;
        this.authenticator = authenticator;
        this.userIDRetentionTimeout = userIDRetentionTimeout;

        listener = new LifecycleEventAdapter()
        {
          @Override
          protected void onActivated(ILifecycle lifecycle)
          {
            if (lifecycle == RepositoryExposure.this.repository)
            {
              RepositoryExposure.this.registration.activateRepository(RepositoryExposure.this);
            }
          }

          @Override
          protected void onAboutToDeactivate(ILifecycle lifecycle)
          {
            if (lifecycle == RepositoryExposure.this.repository)
            {
              RepositoryExposure.this.registration.deactivateRepository(RepositoryExposure.this);
            }
          }
        };
      }
    }

    /**
     * Resolves active, explicitly configured aliases without exposing other repositories in the managed container.
     *
     * @author Eike Stepper
     */
    private static final class ConfiguredRepositoryProvider implements CDORestRepositoryProvider
    {
      private final Map<String, IRepository> repositories = new HashMap<>();

      private final Map<String, CDORestAuthenticator> authenticators = new HashMap<>();

      private final Map<String, Long> userIDRetentionTimeouts = new HashMap<>();

      public ConfiguredRepositoryProvider()
      {
      }

      @Override
      public synchronized IRepository getRepository(String name)
      {
        return repositories.get(name);
      }

      @Override
      public synchronized Set<String> getRepositoryNames()
      {
        return Set.copyOf(repositories.keySet());
      }

      @Override
      public synchronized CDORestAuthenticator getAuthenticator(String alias)
      {
        return authenticators.get(alias);
      }

      @Override
      public synchronized long getUserIDRetentionTimeout(String alias)
      {
        return userIDRetentionTimeouts.getOrDefault(alias, -1L);
      }

      private synchronized void expose(String alias, IRepository repository, CDORestAuthenticator authenticator, long userIDRetentionTimeout)
      {
        if (repositories.containsKey(alias))
        {
          throw new IllegalArgumentException("REST repository alias is already active: " + alias);
        }

        repositories.put(alias, repository);

        if (authenticator != null)
        {
          authenticators.put(alias, authenticator);
        }

        userIDRetentionTimeouts.put(alias, userIDRetentionTimeout);
      }

      private synchronized void hide(String alias, IRepository repository)
      {
        if (repositories.get(alias) == repository)
        {
          repositories.remove(alias);
          authenticators.remove(alias);
          userIDRetentionTimeouts.remove(alias);
        }
      }
    }
  }
}
