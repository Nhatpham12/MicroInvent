package com.microinvent.rental.repository;

import com.microinvent.rental.domain.RentalReturn;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RentalReturnRepository extends JpaRepository<RentalReturn, Integer> {
}
