package com.wangzan101.mika.voice.model

import com.wangzan101.mika.settings.Provider

/** A voice model a connected chat account can provide but that is not in the voice catalog yet. */
data class ProviderVoiceOffer(val provider: Provider, val model: VoiceModel)

/**
 * Voice models a chat account provides by itself, so users never register the same key twice.
 * Data-driven: every [VoiceVendor] declares which chat accounts share its key ([VoiceVendor.chatAccounts]);
 * a chat account matching a declaration gets all of that vendor's built-in voice models. Anything else goes through the custom form.
 */
object ProviderVoiceOffers {
    fun serviceId(providerId: String) = "provider:$providerId"

    fun offers(provider: Provider): List<VoiceModel> {
        val service = serviceId(provider.id)
        return VoiceVendors.all.flatMap { it.chatModels(provider, service) }.distinctBy { it.id }
    }

    /** Offers from [providers] whose capability is not already in the catalog for that model. */
    fun pending(providers: List<Provider>, snapshot: VoiceCatalogSnapshot): List<ProviderVoiceOffer> =
        providers.flatMap { provider ->
            offers(provider).filter { offer ->
                val existing = snapshot.models.firstOrNull { it.serviceId == offer.serviceId && it.id == offer.id }
                existing == null || !existing.capabilities.containsAll(offer.capabilities)
            }.map { ProviderVoiceOffer(provider, it) }
        }

    /**
     * Writes [offer] into the catalog under the account's provider service and returns the capability reference.
     * An existing service keeps its identity (so verifications survive); an existing model keeps its bindings.
     */
    fun adopt(catalog: VoiceCatalogStore, provider: Provider, offer: VoiceModel, capability: VoiceCapability): VoiceModelRef {
        require(capability in offer.capabilities) { "Offer does not provide $capability" }
        val service = serviceId(provider.id)
        val snapshot = catalog.state.value
        if (snapshot.services.none { it.id == service }) {
            catalog.upsertService(VoiceService(service, provider.name, VoiceAccount.ExistingProvider(provider.id)))
        }
        val existing = snapshot.models.firstOrNull { it.serviceId == service && it.id == offer.id }
        val merged = existing?.copy(
            stt = existing.stt ?: offer.stt,
            tts = existing.tts ?: offer.tts,
            realtime = existing.realtime ?: offer.realtime,
        ) ?: offer.copy(serviceId = service)
        if (merged != existing) catalog.upsertModel(merged)
        return VoiceModelRef(service, offer.id, capability)
    }
}
