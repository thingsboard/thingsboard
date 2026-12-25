// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.dao.device;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionalEventListener;
import org.thingsboard.common.util.SslUtil;
import org.thingsboard.server.common.data.Device;
import org.thingsboard.server.common.data.DeviceProfile;
import org.thingsboard.server.common.data.DeviceProfileProvisionType;
import org.thingsboard.server.common.data.StringUtils;
import org.thingsboard.server.common.data.id.DeviceCertificateRevocationId;
import org.thingsboard.server.common.data.id.DeviceId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.id.UserId;
import org.thingsboard.server.common.data.page.PageData;
import org.thingsboard.server.common.data.page.PageLink;
import org.thingsboard.server.common.data.security.DeviceCertificateRevocation;
import org.thingsboard.server.common.data.security.DeviceCredentials;
import org.thingsboard.server.common.msg.EncryptionUtil;
import org.thingsboard.server.dao.DaoUtil;
import org.thingsboard.server.dao.entity.AbstractCachedEntityService;
import org.thingsboard.server.dao.service.validator.DeviceCertificateRevocationDataValidator;
import org.thingsboard.server.exception.DataValidationException;

import java.security.cert.CertificateEncodingException;
import java.security.cert.X509Certificate;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.thingsboard.server.dao.service.Validator.validateId;
import static org.thingsboard.server.dao.service.Validator.validatePageLink;

@Slf4j
@Service
@RequiredArgsConstructor
public class DeviceCertificateRevocationServiceImpl extends AbstractCachedEntityService<DeviceCertificateRevocationCacheKey, DeviceCertificateRevocation, DeviceCertificateRevocationEvictEvent> implements DeviceCertificateRevocationService {

    private static final String INCORRECT_TENANT_ID = "Incorrect tenantId ";
    private static final String INCORRECT_REVOCATION_ID = "Incorrect revocationId ";
    private static final Set<String> ALLOWED_SORT_PROPERTIES = Set.of("createdTime", "subject", "issuer", "serialNumber", "notAfter", "reason");

    private final DeviceCertificateRevocationDao revocationDao;
    private final DeviceCertificateRevocationDataValidator revocationValidator;
    private final DeviceCredentialsService deviceCredentialsService;
    private final DeviceProfileService deviceProfileService;
    private final DeviceService deviceService;

    // Not a plain evict: with Redis, it doesn't stop a concurrent lookup from caching the value it read before the change
    @TransactionalEventListener(classes = DeviceCertificateRevocationEvictEvent.class)
    @Override
    public void handleEvictEvent(DeviceCertificateRevocationEvictEvent event) {
        cache.evictOrPut(DeviceCertificateRevocationCacheKey.of(event.tenantId(), event.certificateTbsHash()), event.revocation());
    }

    @Override
    public DeviceCertificateRevocation revokeCertificate(TenantId tenantId, String certificatePem, DeviceId deviceId, String reason, UserId revokedBy) {
        log.trace("[{}] Executing revokeCertificate, deviceId [{}]", tenantId, deviceId);
        validateId(tenantId, id -> INCORRECT_TENANT_ID + id);
        X509Certificate certificate = parseCertificate(certificatePem);
        String certificateHash = getCertificateHash(certificate);
        DeviceId boundDeviceId = deviceId != null ? deviceId : findBoundDeviceId(tenantId, certificateHash);
        if (boundDeviceId == null && isDeviceProfileCertificate(tenantId, certificateHash)) {
            throw new DataValidationException("Certificate of a device profile can't be revoked! To stop trusting it, change the certificate on the device profile.");
        }
        DeviceCertificateRevocation revocation = new DeviceCertificateRevocation();
        revocation.setTenantId(tenantId);
        revocation.setDeviceId(boundDeviceId);
        revocation.setCertificateHash(certificateHash);
        revocation.setCertificateTbsHash(getCertificateTbsHash(certificate));
        revocation.setSerialNumber(certificate.getSerialNumber().toString(16));
        revocation.setIssuer(certificate.getIssuerX500Principal().getName());
        revocation.setSubject(certificate.getSubjectX500Principal().getName());
        revocation.setNotBefore(certificate.getNotBefore().getTime());
        revocation.setNotAfter(certificate.getNotAfter().getTime());
        revocation.setReason(StringUtils.isNotBlank(reason) ? reason.trim() : null);
        revocation.setRevokedBy(revokedBy);
        revocationValidator.validate(revocation, DeviceCertificateRevocation::getTenantId);
        try {
            DeviceCertificateRevocation saved = revocationDao.save(tenantId, revocation);
            publishEvictEvent(new DeviceCertificateRevocationEvictEvent(tenantId, saved.getCertificateTbsHash(), saved));
            return saved;
        } catch (Exception e) {
            ConstraintViolationException cve = DaoUtil.extractConstraintViolationException(e).orElse(null);
            if (cve != null && DaoUtil.constraintNameMatches(cve.getConstraintName(), "device_certificate_revocation_hash_unq_key")) {
                throw new DataValidationException("Certificate is already revoked!");
            }
            throw e;
        }
    }

    @Override
    public boolean isRevoked(TenantId tenantId, String certificateTbsHash) {
        log.trace("[{}] Executing isRevoked [{}]", tenantId, certificateTbsHash);
        if (tenantId == null || StringUtils.isEmpty(certificateTbsHash)) {
            return false;
        }
        return cache.getAndPutInTransaction(DeviceCertificateRevocationCacheKey.of(tenantId, certificateTbsHash),
                () -> revocationDao.findByTenantIdAndCertificateTbsHash(tenantId, certificateTbsHash),
                true) != null;
    }

    @Override
    public DeviceCertificateRevocation findRevocationByCertificatePem(TenantId tenantId, String certificatePem) {
        log.trace("[{}] Executing findRevocationByCertificatePem", tenantId);
        validateId(tenantId, id -> INCORRECT_TENANT_ID + id);
        String certificateTbsHash = getCertificateTbsHash(parseCertificate(certificatePem));
        DeviceCertificateRevocation revocation = cache.getAndPutInTransaction(DeviceCertificateRevocationCacheKey.of(tenantId, certificateTbsHash),
                () -> revocationDao.findByTenantIdAndCertificateTbsHash(tenantId, certificateTbsHash),
                true);
        // A copy: Caffeine returns the cached instance
        return revocation != null ? new DeviceCertificateRevocation(revocation) : null;
    }

    @Override
    public DeviceCertificateRevocation findRevocationById(TenantId tenantId, DeviceCertificateRevocationId revocationId) {
        log.trace("[{}] Executing findRevocationById [{}]", tenantId, revocationId);
        validateId(revocationId, id -> INCORRECT_REVOCATION_ID + id);
        return revocationDao.findById(tenantId, revocationId.getId());
    }

    @Override
    public PageData<DeviceCertificateRevocation> findRevocationsByTenantId(TenantId tenantId, PageLink pageLink) {
        log.trace("[{}] Executing findRevocationsByTenantId, pageLink [{}]", tenantId, pageLink);
        validateId(tenantId, id -> INCORRECT_TENANT_ID + id);
        validatePageLink(pageLink, ALLOWED_SORT_PROPERTIES);
        return revocationDao.findByTenantId(tenantId, pageLink);
    }

    @Override
    public void deleteRevocation(TenantId tenantId, DeviceCertificateRevocationId revocationId) {
        log.trace("[{}] Executing deleteRevocation [{}]", tenantId, revocationId);
        validateId(revocationId, id -> INCORRECT_REVOCATION_ID + id);
        DeviceCertificateRevocation revocation = revocationDao.findById(tenantId, revocationId.getId());
        if (revocation == null) {
            return;
        }
        revocationDao.removeById(tenantId, revocationId.getId());
        publishEvictEvent(new DeviceCertificateRevocationEvictEvent(revocation.getTenantId(), revocation.getCertificateTbsHash(), null));
    }

    @Override
    public void deleteRevocationsByTenantId(TenantId tenantId) {
        log.trace("[{}] Executing deleteRevocationsByTenantId", tenantId);
        validateId(tenantId, id -> INCORRECT_TENANT_ID + id);
        revocationDao.removeByTenantId(tenantId);
    }

    @Override
    public int deleteRevocationsExpiredBefore(long ts) {
        return revocationDao.deleteAllByNotAfterBefore(ts);
    }

    private DeviceId findBoundDeviceId(TenantId tenantId, String certificateHash) {
        // X.509 and LwM2M X.509 credentials with a stored certificate use the certificate hash as credentials id
        DeviceCredentials credentials = deviceCredentialsService.findDeviceCredentialsByCredentialsId(certificateHash);
        if (credentials == null || credentials.getDeviceId() == null) {
            return null;
        }
        Device device = deviceService.findDeviceById(tenantId, credentials.getDeviceId());
        return device != null && tenantId.equals(device.getTenantId()) ? device.getId() : null;
    }

    private boolean isDeviceProfileCertificate(TenantId tenantId, String certificateHash) {
        DeviceProfile deviceProfile = deviceProfileService.findDeviceProfileByProvisionDeviceKey(certificateHash);
        return deviceProfile != null && tenantId.equals(deviceProfile.getTenantId())
                && DeviceProfileProvisionType.X509_CERTIFICATE_CHAIN.equals(deviceProfile.getProvisionType());
    }

    private static X509Certificate parseCertificate(String certificatePem) {
        if (StringUtils.isBlank(certificatePem)) {
            throw new DataValidationException("Certificate should be specified!");
        }
        List<X509Certificate> certificates;
        try {
            certificates = SslUtil.readCertFile(certificatePem.lines().map(String::trim).collect(Collectors.joining("\n")));
        } catch (Exception e) {
            throw new DataValidationException("Invalid certificate: " + e.getMessage());
        }
        if (certificates == null || certificates.isEmpty()) {
            throw new DataValidationException("Invalid certificate: no X.509 certificate found in PEM!");
        }
        if (certificates.size() > 1) {
            throw new DataValidationException("Specify a single certificate, not a certificate chain!");
        }
        return certificates.get(0);
    }

    private static String getCertificateTbsHash(X509Certificate certificate) {
        try {
            return EncryptionUtil.getCertificateTbsHash(certificate);
        } catch (CertificateEncodingException e) {
            throw new DataValidationException("Invalid certificate: " + e.getMessage());
        }
    }

    // The hash X.509 credentials use as id: from the parsed certificate, not the PEM text
    private static String getCertificateHash(X509Certificate certificate) {
        try {
            return EncryptionUtil.getSha3Hash(Base64.getEncoder().encodeToString(certificate.getEncoded()));
        } catch (CertificateEncodingException e) {
            throw new DataValidationException("Invalid certificate: " + e.getMessage());
        }
    }

}
