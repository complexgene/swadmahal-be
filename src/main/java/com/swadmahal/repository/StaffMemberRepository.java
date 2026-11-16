package com.swadmahal.repository;

import com.swadmahal.model.StaffMember;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface StaffMemberRepository extends JpaRepository<StaffMember, Long> {

    List<StaffMember> findByActiveTrueOrderByNameAsc();
}
