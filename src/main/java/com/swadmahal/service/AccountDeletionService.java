package com.swadmahal.service;

import com.swadmahal.model.Customer;
import com.swadmahal.repository.CustomerAddressRepository;
import com.swadmahal.repository.CustomerFcmTokenRepository;
import com.swadmahal.repository.CustomerRepository;
import com.swadmahal.repository.FeedbackRepository;
import com.swadmahal.repository.OrderRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Customer-initiated account deletion (required by App Store guideline
 * 5.1.1(v)). Removes the customer profile, saved addresses and push token;
 * past orders and feedback are kept for sales/accounting but stripped of
 * name, phone and address so they no longer identify the person.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AccountDeletionService {

    private final CustomerRepository customerRepository;
    private final CustomerAddressRepository addressRepository;
    private final CustomerFcmTokenRepository fcmTokenRepository;
    private final OrderRepository orderRepository;
    private final FeedbackRepository feedbackRepository;

    /** @return false if no such customer */
    @Transactional
    public boolean deleteCustomer(Long customerId) {
        Customer customer = customerRepository.findById(customerId).orElse(null);
        if (customer == null) return false;
        String phone = customer.getPhone();

        int orders = orderRepository.anonymiseForMobile(phone, "DELETED-" + customerId);
        int feedback = feedbackRepository.anonymiseForMobile(phone);
        int addresses = addressRepository.deleteAllForMobile(phone);
        fcmTokenRepository.deleteByMobileNumber(phone);
        customerRepository.delete(customer);

        log.info("[Account] Customer {} deleted — {} order(s) and {} feedback anonymised, {} address(es) removed",
                customerId, orders, feedback, addresses);
        return true;
    }
}
