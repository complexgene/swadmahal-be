package com.swadmahal.repository;

import com.swadmahal.model.CustomerAddress;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface CustomerAddressRepository extends JpaRepository<CustomerAddress, Long> {

    List<CustomerAddress> findByMobileNumberOrderByIsDefaultDescIdAsc(String mobileNumber);

    Optional<CustomerAddress> findByIdAndMobileNumber(Long id, String mobileNumber);

    @Modifying
    @Query("UPDATE CustomerAddress a SET a.isDefault = false WHERE a.mobileNumber = :mobile")
    void clearDefaultForMobile(@Param("mobile") String mobileNumber);

    @Modifying
    @Query("DELETE FROM CustomerAddress a WHERE a.mobileNumber = :mobile")
    int deleteAllForMobile(@Param("mobile") String mobileNumber);
}
