#include "models.h"
#include "llama-flux.h"

namespace flux2 {
// Klein and Klein Base share their geometry. Only dev embeds guidance.
struct layout {
    llm_type size;
    int dual, single, features;
};

static layout dimensions(int hidden) {
    switch (hidden) {
        case 3072: return {LLM_TYPE_4B,  5, 20, llama_flux::klein_4b_features};
        case 4096: return {LLM_TYPE_9B,  8, 24, llama_flux::klein_9b_features};
        case 6144: return {LLM_TYPE_32B, 8, 48, llama_flux::mistral_features};
        default: throw std::invalid_argument("Unsupported FLUX.2 hidden size");
    }
}

static llama_model_flux::geometry geometry(int hidden) {
    const auto dims = dimensions(hidden);
    return {2, dims.size, hidden, 3 * hidden, dims.dual + dims.single,
            llama_flux::latent_dim, dims.features, 32, 2000.0f};
}

constexpr char image_mod[] = "double_stream_modulation_img.lin";
constexpr char text_mod[] = "double_stream_modulation_txt.lin";
constexpr char single_mod[] = "single_stream_modulation.lin";
} // namespace flux2

llama_model_flux_2::llama_model_flux_2(const llama_model_params & params, int hidden) :
    llama_model_flux_dev(params, flux2::geometry(hidden), flux2::dimensions(hidden).dual, LLM_FFN_SWIGLU) {}

void llama_model_flux_2::load_arch_tensors(llama_model_loader & ml) {
    llama_model_flux_dev::load_arch_tensors(ml);
    // Each stream shares modulation across all its blocks.
    const int d = config.hidden;
    image_mod  = load_projection(flux2::image_mod,  d, 6*d, 0);
    text_mod   = load_projection(flux2::text_mod,   d, 6*d, 0);
    single_mod = load_projection(flux2::single_mod, d, 3*d, double_blocks.size());
}
