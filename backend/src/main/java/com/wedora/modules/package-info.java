/**
 * Business modules of the Wedora modular monolith.
 *
 * <p>Each module (for example {@code wedding}, {@code invitation}, {@code guest}) lives in its own
 * sub-package and owns its controllers, services, repositories and entities. Modules must not reach
 * into each other's internals; cross-module access goes through a module's public service API.
 * Modules are added by the ticket that introduces the corresponding feature.
 */
package com.wedora.modules;
