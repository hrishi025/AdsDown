//! Certificate authority generation for HTTPS filtering.
//!
//! Generates an ECDSA P-256 CA on device with proper CA flags and a named subject.

use base64::Engine;
use rcgen::{BasicConstraints, CertificateParams, DnType, IsCa, KeyPair, KeyUsagePurpose, date_time_ymd};

#[derive(Clone)]
pub struct CaInfo {
    pub cert_pem: String,
    pub key_pkcs8_b64: String,
}

pub fn generate_ca() -> Result<CaInfo, String> {
    let key_pair = KeyPair::generate().map_err(|e| e.to_string())?;
    let mut params = CertificateParams::default();
    params.distinguished_name.push(DnType::CommonName, "AdsDown Personal CA");
    params.distinguished_name.push(DnType::OrganizationName, "AdsDown");
    params.is_ca = IsCa::Ca(BasicConstraints::Constrained(0));
    params.key_usages = vec![KeyUsagePurpose::DigitalSignature, KeyUsagePurpose::KeyCertSign, KeyUsagePurpose::CrlSign];
    params.not_before = date_time_ymd(2025, 1, 1);
    params.not_after = date_time_ymd(2035, 12, 31);
    let cert = params.self_signed(&key_pair).map_err(|e| e.to_string())?;
    let key_pkcs8_b64 = base64::engine::general_purpose::STANDARD.encode(key_pair.serialize_der());
    Ok(CaInfo { cert_pem: cert.pem(), key_pkcs8_b64 })
}

#[cfg(test)]
mod tests {
    #[test]
    fn generates_named_ca() {
        let ca = super::generate_ca().unwrap();
        assert!(ca.cert_pem.starts_with("-----BEGIN CERTIFICATE-----"));
        assert!(!ca.key_pkcs8_b64.is_empty());
    }
}
