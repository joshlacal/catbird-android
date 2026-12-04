use catbird_mls::{
    CatbirdMlsClient, CatbirdMlsClientConfig, PlatformChangeObserver, PlatformKeyStore,
    PlatformTransport,
};
use std::sync::Arc;

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum FixtureError {
    #[error("{reason}")]
    Open { reason: String },
}

#[uniffi::export]
/// Open the synthetic protocol backend used by JVM and instrumentation tests.
#[allow(clippy::needless_pass_by_value)]
fn open_fixture(
    config: CatbirdMlsClientConfig,
    keystore: Arc<dyn PlatformKeyStore>,
    transport: Arc<dyn PlatformTransport>,
    observer: Option<Arc<dyn PlatformChangeObserver>>,
) -> Result<Arc<CatbirdMlsClient>, FixtureError> {
    CatbirdMlsClient::open(
        config,
        keystore,
        catbird_mls::client::traits::in_memory_public_reads(transport),
        observer,
    )
    .map_err(|e| FixtureError::Open {
        reason: e.to_string(),
    })
}

uniffi::setup_scaffolding!();
