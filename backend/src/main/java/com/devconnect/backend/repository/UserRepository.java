package com.devconnect.backend.repository;

import com.devconnect.backend.model.User;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface UserRepository extends JpaRepository<User, Long> {
    Optional<User> findByUsername(String username);
    Optional<User> findByEmail(String email);
    Optional<User> findByUsernameIgnoreCase(String username);
    Optional<User> findByEmailIgnoreCase(String email);
    Optional<User> findByGoogleSub(String googleSub);
    Boolean existsByUsername(String username);
    Boolean existsByUsernameIgnoreCase(String username);
    Boolean existsByEmail(String email);
    Boolean existsByEmailIgnoreCase(String email);
    Boolean existsByGoogleSub(String googleSub);
    Page<User> findByIdNotAndUsernameContainingIgnoreCaseOrderByUsernameAsc(Long excludedUserId, String username, Pageable pageable);
    Page<User> findByIdNotOrderByUsernameAsc(Long excludedUserId, Pageable pageable);
}
