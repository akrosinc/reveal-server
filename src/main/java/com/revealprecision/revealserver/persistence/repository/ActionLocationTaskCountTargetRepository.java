package com.revealprecision.revealserver.persistence.repository;

import com.revealprecision.revealserver.persistence.domain.ActionLocationTaskCountTarget;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface ActionLocationTaskCountTargetRepository extends
    JpaRepository<ActionLocationTaskCountTarget, UUID> {

  List<ActionLocationTaskCountTarget> findByInstance_IdentifierAndLocation_Identifier(
      UUID instanceIdentifier, UUID locationIdentifier);

  Optional<ActionLocationTaskCountTarget> findByInstance_IdentifierAndLocation_IdentifierAndAction_Identifier(
      UUID instanceIdentifier, UUID locationIdentifier, UUID actionIdentifier);
}
