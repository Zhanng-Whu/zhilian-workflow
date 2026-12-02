package com.ainodes.modules.publication.infrastructure.persistence;
import com.ainodes.modules.publication.domain.PublicationAttempt;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;
public interface PublicationAttemptRepository extends JpaRepository<PublicationAttempt, String> {
    Optional<PublicationAttempt> findByIdempotencyKey(String idempotencyKey);
}
