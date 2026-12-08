package com.microinvent.inventory.service;

import com.microinvent.inventory.domain.Warehouse;
import com.microinvent.inventory.repository.WarehouseRepository;

/** Giả lập kết quả WarehouseRepository#shareLock / #exclusiveLock từ 1 entity kho trong unit test. */
final class WarehouseStates {

    private WarehouseStates() {
    }

    static WarehouseRepository.WarehouseState of(Warehouse w) {
        return new WarehouseRepository.WarehouseState() {
            @Override
            public Integer getId() {
                return w.getId();
            }

            @Override
            public String getCode() {
                return w.getCode();
            }

            @Override
            public String getName() {
                return w.getName();
            }

            @Override
            public String getStatus() {
                return w.getStatus().name();
            }

            @Override
            public Boolean getStocktakeLocked() {
                return w.isStocktakeLocked();
            }
        };
    }
}
