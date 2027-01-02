use catbird_mls::{
    client,
    ffi::callbacks::{PlatformKeyStore, PlatformTransport},
    CatbirdMlsClient, CatbirdMlsClientConfig, MLSError, PlatformChangeObserver,
    PlatformHttpRequest, PlatformHttpResponse,
};
use std::sync::Arc;

// This isolated helper targets the recorded 54abefc7 mobile callback ABI.
// The SDK adapters are crate-private. These two structs are the unchanged
// implementations from catbird-mls/src/ffi/callbacks.rs at that revision.
struct FfiPlatformKeyStoreAdapter(Arc<dyn PlatformKeyStore>);

impl crate::client::PlatformKeyStore for FfiPlatformKeyStoreAdapter {
    fn load_or_create_db_key(&self, account_did_hash: String) -> Result<Vec<u8>, MLSError> {
        self.0
            .load_or_create_db_key(account_did_hash)
            .map_err(MLSError::from)
    }

    fn load_signature_keypair(&self, key_id: String) -> Result<Option<Vec<u8>>, MLSError> {
        self.0
            .load_signature_keypair(key_id)
            .map_err(MLSError::from)
    }

    fn store_signature_keypair(
        &self,
        key_id: String,
        keypair_bytes: Vec<u8>,
    ) -> Result<(), MLSError> {
        self.0
            .store_signature_keypair(key_id, keypair_bytes)
            .map_err(MLSError::from)
    }

    fn delete_account_keys(&self, account_did_hash: String) -> Result<(), MLSError> {
        self.0
            .delete_account_keys(account_did_hash)
            .map_err(MLSError::from)
    }

    fn load_cached_chat_dpop_token(
        &self,
        account_did_hash: String,
    ) -> Result<Option<String>, MLSError> {
        self.0
            .load_cached_chat_dpop_token(account_did_hash)
            .map_err(MLSError::from)
    }

    fn store_cached_chat_dpop_token(
        &self,
        account_did_hash: String,
        token: String,
        expires_at_ms: i64,
    ) -> Result<(), MLSError> {
        self.0
            .store_cached_chat_dpop_token(account_did_hash, token, expires_at_ms)
            .map_err(MLSError::from)
    }
}

struct FfiPlatformTransportAdapter(Arc<dyn PlatformTransport>);

impl crate::client::PlatformTransport for FfiPlatformTransportAdapter {
    fn execute_http(&self, request: PlatformHttpRequest) -> Result<PlatformHttpResponse, MLSError> {
        self.0.execute_http(request).map_err(MLSError::from)
    }

    fn connect_realtime_stream(
        &self,
        home_ds_endpoint: String,
        cursor_seq: Option<i64>,
    ) -> Result<(), MLSError> {
        self.0
            .connect_realtime_stream(home_ds_endpoint, cursor_seq)
            .map_err(MLSError::from)
    }

    fn disconnect_realtime_stream(&self) -> Result<(), MLSError> {
        self.0.disconnect_realtime_stream().map_err(MLSError::from)
    }
}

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
    let keystore = Arc::new(FfiPlatformKeyStoreAdapter(keystore));
    let transport = Arc::new(FfiPlatformTransportAdapter(transport));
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
