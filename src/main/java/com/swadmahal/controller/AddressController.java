package com.swadmahal.controller;

import com.swadmahal.dto.AddressRequest;
import com.swadmahal.dto.AddressResponse;
import com.swadmahal.model.CustomerAddress;
import com.swadmahal.repository.CustomerAddressRepository;
import jakarta.transaction.Transactional;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/addresses")
@RequiredArgsConstructor
public class AddressController {

    private final CustomerAddressRepository repo;

    // GET /v1/addresses?mobile=91XXXXXXXXXX
    @GetMapping
    public ResponseEntity<List<AddressResponse>> getAddresses(@RequestParam String mobile) {
        return ResponseEntity.ok(
            repo.findByMobileNumberOrderByIsDefaultDescIdAsc(mobile)
                .stream().map(AddressResponse::from).toList()
        );
    }

    // POST /v1/addresses?mobile=91XXXXXXXXXX
    @PostMapping
    @Transactional
    public ResponseEntity<AddressResponse> addAddress(
            @RequestParam String mobile,
            @Valid @RequestBody AddressRequest req) {

        boolean isFirst = repo.findByMobileNumberOrderByIsDefaultDescIdAsc(mobile).isEmpty();

        // If this is the first address or flagged default, clear existing defaults first
        if (isFirst || req.isDefault()) {
            repo.clearDefaultForMobile(mobile);
        }

        CustomerAddress address = new CustomerAddress();
        address.setMobileNumber(mobile);
        address.setTitle(req.getTitle());
        address.setFullAddress(req.getFullAddress());
        address.setDefault(isFirst || req.isDefault());
        address.setLatitude(req.getLatitude());
        address.setLongitude(req.getLongitude());

        return ResponseEntity.ok(AddressResponse.from(repo.save(address)));
    }

    // PUT /v1/addresses/{id}?mobile=91XXXXXXXXXX
    @PutMapping("/{id}")
    @Transactional
    public ResponseEntity<AddressResponse> updateAddress(
            @PathVariable Long id,
            @RequestParam String mobile,
            @Valid @RequestBody AddressRequest req) {

        return repo.findByIdAndMobileNumber(id, mobile)
            .map(address -> {
                if (req.isDefault()) {
                    repo.clearDefaultForMobile(mobile);
                    address.setDefault(true);
                }
                address.setTitle(req.getTitle());
                address.setFullAddress(req.getFullAddress());
                address.setLatitude(req.getLatitude());
                address.setLongitude(req.getLongitude());
                return ResponseEntity.ok(AddressResponse.from(repo.save(address)));
            })
            .orElse(ResponseEntity.notFound().build());
    }

    // DELETE /v1/addresses/{id}?mobile=91XXXXXXXXXX
    @DeleteMapping("/{id}")
    @Transactional
    public ResponseEntity<Map<String, String>> deleteAddress(
            @PathVariable Long id,
            @RequestParam String mobile) {

        return repo.findByIdAndMobileNumber(id, mobile)
            .map(address -> {
                repo.delete(address);
                // If we deleted the default, promote the next address
                if (address.isDefault()) {
                    repo.findByMobileNumberOrderByIsDefaultDescIdAsc(mobile)
                        .stream().findFirst().ifPresent(next -> {
                            next.setDefault(true);
                            repo.save(next);
                        });
                }
                return ResponseEntity.ok(Map.of("deleted", id.toString()));
            })
            .orElse(ResponseEntity.notFound().build());
    }

    // PUT /v1/addresses/{id}/default?mobile=91XXXXXXXXXX
    @PutMapping("/{id}/default")
    @Transactional
    public ResponseEntity<AddressResponse> setDefault(
            @PathVariable Long id,
            @RequestParam String mobile) {

        return repo.findByIdAndMobileNumber(id, mobile)
            .map(address -> {
                repo.clearDefaultForMobile(mobile);
                address.setDefault(true);
                return ResponseEntity.ok(AddressResponse.from(repo.save(address)));
            })
            .orElse(ResponseEntity.notFound().build());
    }
}
