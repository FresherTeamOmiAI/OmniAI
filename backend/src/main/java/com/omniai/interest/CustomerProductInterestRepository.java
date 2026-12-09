package com.omniai.interest;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface CustomerProductInterestRepository extends JpaRepository<CustomerProductInterest, Long> {

    /** Mới nhất trước (index V46 {@code (customer_id, created_at DESC)}). */
    List<CustomerProductInterest> findByCustomerIdOrderByCreatedAtDescIdDesc(Long customerId, Pageable page);
}
