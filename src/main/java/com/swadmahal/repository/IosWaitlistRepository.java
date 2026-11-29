package com.swadmahal.repository;

import com.swadmahal.model.IosWaitlistEntry;
import org.springframework.data.jpa.repository.JpaRepository;

public interface IosWaitlistRepository extends JpaRepository<IosWaitlistEntry, Long> {

    boolean existsByPhone(String phone);
}
