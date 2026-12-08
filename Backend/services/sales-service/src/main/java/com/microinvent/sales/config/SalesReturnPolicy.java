package com.microinvent.sales.config;

import com.microinvent.sales.domain.SalesReturn;
import java.math.BigDecimal;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Bảng phí đổi / trả theo số ngày kể từ ngày xuất (SRS 3.8) – {@code microinvent.sales-return.policy} trong
 * application.yml. Số liệu hiện là bảng tạm, sửa trong cấu hình khi có bảng chính thức.
 */
@ConfigurationProperties(prefix = "microinvent.sales-return")
public class SalesReturnPolicy {

    private Map<SalesReturn.Type, List<Tier>> policy = new EnumMap<>(SalesReturn.Type.class);

    public Map<SalesReturn.Type, List<Tier>> getPolicy() {
        return policy;
    }

    public void setPolicy(Map<SalesReturn.Type, List<Tier>> policy) {
        this.policy = policy;
    }

    /** @return % phí cho loại đổi / trả sau {@code days} ngày; rỗng = quá thời hạn nhận đổi / trả */
    public Optional<BigDecimal> rate(SalesReturn.Type type, int days) {
        return policy.getOrDefault(type, List.of()).stream()
                .sorted(Comparator.comparingInt(Tier::getMaxDays))
                .filter(t -> days <= t.getMaxDays())
                .findFirst().map(Tier::getRate);
    }

    /** Số ngày tối đa còn nhận đổi / trả theo loại (để báo lỗi). */
    public int maxDays(SalesReturn.Type type) {
        return policy.getOrDefault(type, List.of()).stream().mapToInt(Tier::getMaxDays).max().orElse(0);
    }

    public static class Tier {
        private int maxDays;
        private BigDecimal rate = BigDecimal.ZERO;

        public int getMaxDays() {
            return maxDays;
        }

        public void setMaxDays(int maxDays) {
            this.maxDays = maxDays;
        }

        public BigDecimal getRate() {
            return rate;
        }

        public void setRate(BigDecimal rate) {
            this.rate = rate;
        }
    }
}
