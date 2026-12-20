#include "models.h"
#include "llama-flux.h"

namespace flux1 {
constexpr int hidden = 3072;
constexpr int double_count = 19;
constexpr int single_count = 38;
constexpr char vector_in[] = "vector_in";
constexpr char double_mod[] = "mod.lin";
constexpr char single_mod[] = "modulation.lin";
} // namespace flux1

llama_model_flux_1_dev::llama_model_flux_1_dev(const llama_model_params & params) :
    llama_model_flux_dev(params, {1, LLM_TYPE_12B, flux1::hidden, 4 * flux1::hidden,
            flux1::double_count + flux1::single_count, llama_flux::dev1_latent_dim, llama_flux::t5_dim, 56, 10000.0f},
            flux1::double_count, LLM_FFN_GELU) {}

void llama_model_flux_1_dev::load_arch_tensors(llama_model_loader & ml) {
    llama_model_flux_dev::load_arch_tensors(ml);
    // CLIP-L conditions each block through its own modulation projection.
    const int d = config.hidden;
    pooled = load_embedder(flux1::vector_in, llama_flux::clip_dim);
    for (int il = 0; il < flux1::double_count; ++il) {
        auto & b = double_blocks[il];
        b.image.mod = load_projection(stream_prefix(il, true)  + flux1::double_mod, d, 6*d, il);
        b.text.mod  = load_projection(stream_prefix(il, false) + flux1::double_mod, d, 6*d, il);
    }
    for (int i = 0; i < flux1::single_count; ++i) {
        single_blocks[i].mod = load_projection(single_prefix(i) + flux1::single_mod, d, 3*d, flux1::double_count + i);
    }
}
