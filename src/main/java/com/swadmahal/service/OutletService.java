package com.swadmahal.service;

import com.swadmahal.model.MenuConfig;
import com.swadmahal.repository.MenuConfigRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Whether the outlet is taking online orders right now: daily IST hours from
 * MenuConfig, overridable from the partner app. Dine-in (QR at the table)
 * isn't gated — those customers are physically at the outlet.
 */
@Service
@RequiredArgsConstructor
public class OutletService {

    public static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter HHMM = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter DISPLAY = DateTimeFormatter.ofPattern("h:mm a", java.util.Locale.ENGLISH);

    private final MenuConfigRepository menuConfigRepo;

    MenuConfig config() {
        return menuConfigRepo.findById(1).orElseGet(MenuConfig::new);
    }

    public boolean isOpenNow() {
        return isOpenAt(config(), LocalTime.now(IST));
    }

    /** The App Store reviewer may be testing at 3 AM IST — never lock them out. */
    public boolean isOpenFor(String mobileNumber) {
        return RiderOtpService.REVIEWER_PHONE.equals(mobileNumber) || isOpenNow();
    }

    static boolean isOpenAt(MenuConfig cfg, LocalTime now) {
        switch (cfg.getOutletMode()) {
            case "OPEN": return true;
            case "CLOSED": return false;
            default:
                LocalTime open = LocalTime.parse(cfg.getOutletOpenTime(), HHMM);
                LocalTime close = LocalTime.parse(cfg.getOutletCloseTime(), HHMM);
                return close.isAfter(open)
                        ? !now.isBefore(open) && now.isBefore(close)
                        : !now.isBefore(open) || now.isBefore(close); // hours past midnight
        }
    }

    /** Customer-facing message for when an order is refused. */
    public String closedMessage() {
        MenuConfig cfg = config();
        if ("CLOSED".equals(cfg.getOutletMode())) {
            return "We're closed right now and not taking orders. Please check back later.";
        }
        return "We're closed right now. We take orders from " + display(cfg.getOutletOpenTime())
                + " to " + display(cfg.getOutletCloseTime()) + " every day.";
    }

    public Map<String, Object> status(boolean reviewer) {
        MenuConfig cfg = config();
        boolean open = reviewer || isOpenAt(cfg, LocalTime.now(IST));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("open", open);
        m.put("mode", cfg.getOutletMode());
        m.put("openTime", cfg.getOutletOpenTime());
        m.put("closeTime", cfg.getOutletCloseTime());
        m.put("hoursLabel", display(cfg.getOutletOpenTime()) + " – " + display(cfg.getOutletCloseTime()));
        m.put("message", open ? "" : closedMessage());
        return m;
    }

    public MenuConfig update(String openTime, String closeTime, String mode) {
        MenuConfig cfg = menuConfigRepo.findById(1).orElseGet(() -> menuConfigRepo.save(new MenuConfig()));
        if (openTime != null) cfg.setOutletOpenTime(LocalTime.parse(openTime, HHMM).format(HHMM));
        if (closeTime != null) cfg.setOutletCloseTime(LocalTime.parse(closeTime, HHMM).format(HHMM));
        if (mode != null) {
            if (!mode.equals("AUTO") && !mode.equals("OPEN") && !mode.equals("CLOSED")) {
                throw new IllegalArgumentException("mode must be AUTO, OPEN or CLOSED");
            }
            cfg.setOutletMode(mode);
        }
        return menuConfigRepo.save(cfg);
    }

    private static String display(String hhmm) {
        return LocalTime.parse(hhmm, HHMM).format(DISPLAY);
    }
}
