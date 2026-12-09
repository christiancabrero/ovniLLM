package com.fold4llm.app.data

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class ModelEntry(
    val id: String,
    val displayName: String,
    val repoId: String,
    val fileName: String,
    val downloadUrl: String,
    val license: String,
    val totalParams: String,
    val activeParams: String,
    val quantization: String,
    val expectedSizeBytes: Long,
    val expectedSha256: String = "",
    val architecture: String = "",
    val isCommunityUncensored: Boolean = false,
    val provenanceNotes: String = "",
    val localPath: String = "",
    val importedWithoutCopy: Boolean = false,
    val verifiedSha256: String = "",
    val isFavorite: Boolean = false,
    val categoryTags: List<String> = emptyList()
) {
    val isDownloaded: Boolean
        get() = localPath.isNotBlank() && File(localPath).exists() && File(localPath).length() > 1024L
}

object ModelCatalog {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    val curatedDefaults: List<ModelEntry> = listOf(
        // === TIER 1: MoE 4-7 GB (CPU ARMv9 0 MB DMA-BUF, holgados en HyperOS 3) ===
        ModelEntry(
            id = "granite-4.0-h-tiny-q4_k_m",
            displayName = "IBM Granite 4.0 H-Tiny Oficial (Q4_K_M · MoE Híbrido)",
            repoId = "ibm-granite/granite-4.0-h-tiny-GGUF",
            fileName = "granite-4.0-h-tiny-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/ibm-granite/granite-4.0-h-tiny-GGUF/resolve/main/granite-4.0-h-tiny-Q4_K_M.gguf",
            license = "Apache-2.0",
            totalParams = "7B MoE (Mamba-2 + Atención)",
            activeParams = "~1.0B/token",
            quantization = "Q4_K_M (3.94 GiB)",
            expectedSizeBytes = 4_230_976_352L,
            expectedSha256 = "5a38b08c441ae1adbafb1d2b8a7167e0d48734d83af68b268cefea1eec553dcd",
            architecture = "granitehybrid",
            isCommunityUncensored = false,
            provenanceNotes = "Verificado in-app en Fold 4: 85.4 tok/s prefill, 18.7–20.5 tok/s decode, 4,430 MB PSS, 3/3 aguja PASS y estabilidad ±2.1 %."
        ),
        ModelEntry(
            id = "lfm25-8b-a1b-hermes-abliterated-q4_k_m",
            displayName = "LFM2.5-8B-A1B Hermes Abliterated (Q4_K_M · MoE Recomendado)",
            repoId = "mradermacher/LFM2.5-8B-A1B-Hermes-Agentic-Coder-Abliterated-v3-i1-GGUF",
            fileName = "LFM2.5-8B-A1B-Hermes-Abliterated.i1-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/mradermacher/LFM2.5-8B-A1B-Hermes-Agentic-Coder-Abliterated-v3-i1-GGUF/resolve/main/LFM2.5-8B-A1B-Hermes-Agentic-Coder-Abliterated-v3.i1-Q4_K_M.gguf",
            license = "LFM Open License v1.0 (derivado de LiquidAI/LFM2.5-8B-A1B)",
            totalParams = "8.5B MoE",
            activeParams = "~1.5B/token",
            quantization = "i1-Q4_K_M (4-bit imatrix · 4.79 GiB)",
            expectedSizeBytes = 5_155_562_176L,
            expectedSha256 = "b9b125825f6ba28cee88dc36cb3b0f794f87e1cc00b3065dc7205466cd677500",
            architecture = "lfm2moe",
            isCommunityUncensored = true,
            provenanceNotes = "Verificado in-app en Fold 4: 79.8 tok/s prefill, 23.2 tok/s chat, 5,383 MB PSS, 3/3 aguja PASS y 0 MB DMA-BUF."
        ),
        ModelEntry(
            id = "lfm25-8b-a1b-official-q4_k_m",
            displayName = "LiquidAI LFM2.5-8B-A1B Oficial (Q4_K_M · MoE)",
            repoId = "LiquidAI/LFM2.5-8B-A1B-GGUF",
            fileName = "LFM2.5-8B-A1B-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/LiquidAI/LFM2.5-8B-A1B-GGUF/resolve/main/LFM2.5-8B-A1B-Q4_K_M.gguf",
            license = "LFM Open License v1.0",
            totalParams = "8.5B MoE",
            activeParams = "~1.5B/token",
            quantization = "Q4_K_M (4.80 GiB)",
            expectedSizeBytes = 5_160_000_000L,
            architecture = "lfm2moe",
            isCommunityUncensored = false,
            provenanceNotes = "Checkpoint oficial de Liquid AI (21.35 tok/s medidos). Referencia sin ablación con modo razonamiento."
        ),
        ModelEntry(
            id = "moonlight-16b-a3b-obliterated-iq3_xs",
            displayName = "Moonlight-16B-A3B-Instruct Obliterated (i1-IQ3_XS · MoE)",
            repoId = "mradermacher/Moonlight-16B-A3B-Instruct-OBLITERATED-BF16-v1-i1-GGUF",
            fileName = "Moonlight-16B-A3B-Instruct-OBLITERATED.i1-IQ3_XS.gguf",
            downloadUrl = "https://huggingface.co/mradermacher/Moonlight-16B-A3B-Instruct-OBLITERATED-BF16-v1-i1-GGUF/resolve/main/Moonlight-16B-A3B-Instruct-OBLITERATED-BF16-v1.i1-IQ3_XS.gguf",
            license = "MIT (derivado de moonshotai/Moonlight-16B-A3B-Instruct)",
            totalParams = "16B MoE (MLA)",
            activeParams = "~3.0B/token",
            quantization = "i1-IQ3_XS (6.78 GiB)",
            expectedSizeBytes = 7_280_000_000L,
            architecture = "deepseek2",
            isCommunityUncensored = true,
            provenanceNotes = "MoE MLA de 16B/3B de Moonshot AI en 3-bit imatrix (6.78 GiB, holgado bajo 8.7 GB en HyperOS 3)."
        ),
        ModelEntry(
            id = "olmoe-1b-7b-q4_k_m",
            displayName = "OLMoE-1B-7B-0125-Instruct Oficial (Q4_K_M · MoE)",
            repoId = "allenai/OLMoE-1B-7B-0125-Instruct-GGUF",
            fileName = "OLMoE-1B-7B-0125-Instruct-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/allenai/OLMoE-1B-7B-0125-Instruct-GGUF/resolve/main/OLMoE-1B-7B-0125-Instruct-Q4_K_M.gguf",
            license = "Apache-2.0",
            totalParams = "7B MoE (64 expertos)",
            activeParams = "~1.3B/token (top-8)",
            quantization = "Q4_K_M (3.92 GiB)",
            expectedSizeBytes = 4_210_000_000L,
            architecture = "olmoe",
            isCommunityUncensored = false,
            provenanceNotes = "MoE 100% open-source de AllenAI (3.92 GiB en Q4_K_M), muy ligero y estable."
        ),

        // === TIER 2: Compactos 1.5-3 GB (CPU ARMv9 ultra-ligero ~2.2-2.9 GB PSS) ===
        ModelEntry(
            id = "qwen3-4b-2507-abliterated-q4_k_m",
            displayName = "Qwen3-4B-Instruct-2507 Abliterated (Q4_K_M · Compacto)",
            repoId = "mradermacher/Huihui-Qwen3-4B-Instruct-2507-abliterated-GGUF",
            fileName = "Huihui-Qwen3-4B-Instruct-2507-abliterated.Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/mradermacher/Huihui-Qwen3-4B-Instruct-2507-abliterated-GGUF/resolve/main/Huihui-Qwen3-4B-Instruct-2507-abliterated.Q4_K_M.gguf",
            license = "Apache-2.0 (derivado de Qwen/Qwen3-4B-Instruct-2507)",
            totalParams = "4.0B denso",
            activeParams = "4.0B",
            quantization = "Q4_K_M (2.33 GiB)",
            expectedSizeBytes = 2_497_281_312L,
            expectedSha256 = "b1324e2f1bd2e0610d591f54f93e38d90b187f69d1f215f4cace349eade678d7",
            architecture = "qwen3",
            isCommunityUncensored = true,
            provenanceNotes = "Modelo compacto muy solvente en español (2.33 GiB, ~2.8 GB PSS, 0 MB DMA-BUF)."
        ),
        ModelEntry(
            id = "qwen3-4b-official-q4_k_m",
            displayName = "Qwen3-4B Oficial (Q4_K_M · Compacto)",
            repoId = "unsloth/Qwen3-4B-GGUF",
            fileName = "Qwen3-4B-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/unsloth/Qwen3-4B-GGUF/resolve/main/Qwen3-4B-Q4_K_M.gguf",
            license = "Apache-2.0",
            totalParams = "4.0B denso",
            activeParams = "4.0B",
            quantization = "Q4_K_M (2.33 GiB)",
            expectedSizeBytes = 2_497_281_312L,
            expectedSha256 = "f6f851777709861056efcdad3af01da38b31223a3ba26e61a4f8bf3a2195813a",
            architecture = "qwen3",
            isCommunityUncensored = false,
            provenanceNotes = "Checkpoint oficial Qwen3-4B en Q4_K_M (2.33 GiB), gran calidad de razonamiento con consumo mínimo de RAM."
        ),
        ModelEntry(
            id = "llama-3.2-3b-abliterated-q4_k_m",
            displayName = "Llama-3.2-3B-Instruct Abliterated (Q4_K_M · Compacto)",
            repoId = "QuantFactory/Llama-3.2-3B-Instruct-abliterated-GGUF",
            fileName = "Llama-3.2-3B-Instruct-abliterated.Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/QuantFactory/Llama-3.2-3B-Instruct-abliterated-GGUF/resolve/main/Llama-3.2-3B-Instruct-abliterated.Q4_K_M.gguf",
            license = "Llama 3.2 Community License",
            totalParams = "3.2B denso",
            activeParams = "3.2B",
            quantization = "Q4_K_M (1.88 GiB)",
            expectedSizeBytes = 2_019_377_472L,
            expectedSha256 = "e1f2b428e316d8bd1cb5ca13e9649329e299d951fbcee6b3cd0e9f1d646c9fa7",
            architecture = "llama",
            isCommunityUncensored = true,
            provenanceNotes = "Muy ágil en móvil (1.88 GiB, ~2.2 GB PSS) con excelente soporte de diálogo multilingüe."
        ),
        ModelEntry(
            id = "llama-3.2-3b-official-q4_k_m",
            displayName = "Llama-3.2-3B-Instruct Oficial (Q4_K_M · Compacto)",
            repoId = "bartowski/Llama-3.2-3B-Instruct-GGUF",
            fileName = "Llama-3.2-3B-Instruct-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/Llama-3.2-3B-Instruct-GGUF/resolve/main/Llama-3.2-3B-Instruct-Q4_K_M.gguf",
            license = "Llama 3.2 Community License",
            totalParams = "3.2B denso",
            activeParams = "3.2B",
            quantization = "Q4_K_M (1.88 GiB)",
            expectedSizeBytes = 2_019_377_696L,
            expectedSha256 = "6c1a2b41161032677be168d354123594c0e6e67d2b9227c84f296ad037c728ff",
            architecture = "llama",
            isCommunityUncensored = false,
            provenanceNotes = "Referencia oficial Meta Llama 3.2 3B optimizada para dispositivos móviles (1.88 GiB)."
        ),

        // === TIER 3: NPU Hexagon v75 <= 1.25 GB (100% acelerados en NPU en modo AUTO) ===
        ModelEntry(
            id = "qwen3-1.7b-abliterated-q4_0",
            displayName = "Qwen3-1.7B Abliterated (Q4_0 · 100% NPU Hexagon v75)",
            repoId = "bartowski/mlabonne_Qwen3-1.7B-abliterated-GGUF",
            fileName = "mlabonne_Qwen3-1.7B-abliterated-Q4_0.gguf",
            downloadUrl = "https://huggingface.co/bartowski/mlabonne_Qwen3-1.7B-abliterated-GGUF/resolve/main/mlabonne_Qwen3-1.7B-abliterated-Q4_0.gguf",
            license = "Apache-2.0 (derivado de Qwen/Qwen3-1.7B)",
            totalParams = "1.7B denso",
            activeParams = "1.7B",
            quantization = "Q4_0 (0.98 GiB · nativo HTP)",
            expectedSizeBytes = 1_056_782_272L,
            expectedSha256 = "dbd1762d87aa0defead61ac45179ca193898ffdbd737e96a0336b4f6b6801e1d",
            architecture = "qwen3",
            isCommunityUncensored = true,
            provenanceNotes = "Cabe bajo el límite de 1.50 GiB DMA-BUF de HyperOS 3: se ejecuta 100% en Hexagon NPU v75 en modo AUTO."
        ),
        ModelEntry(
            id = "qwen3-1.7b-official-q4_0",
            displayName = "Qwen3-1.7B Oficial (Q4_0 · 100% NPU Hexagon v75)",
            repoId = "unsloth/Qwen3-1.7B-GGUF",
            fileName = "Qwen3-1.7B-Q4_0.gguf",
            downloadUrl = "https://huggingface.co/unsloth/Qwen3-1.7B-GGUF/resolve/main/Qwen3-1.7B-Q4_0.gguf",
            license = "Apache-2.0",
            totalParams = "1.7B denso",
            activeParams = "1.7B",
            quantization = "Q4_0 (0.98 GiB · nativo HTP)",
            expectedSizeBytes = 1_056_782_912L,
            expectedSha256 = "c876f159707a4e4f70e045106c69db15bfc935a4981706fd4f65c6e7ea1e81c5",
            architecture = "qwen3",
            isCommunityUncensored = false,
            provenanceNotes = "Mejor equilibrio calidad/velocidad bajo 1.25 GB: 100% acelerado en Hexagon NPU v75 sin root."
        ),
        ModelEntry(
            id = "lfm25-1.2b-instruct-q4_0",
            displayName = "LiquidAI LFM2.5-1.2B-Instruct Oficial (Q4_0 · Ultra-rápido)",
            repoId = "LiquidAI/LFM2.5-1.2B-Instruct-GGUF",
            fileName = "LFM2.5-1.2B-Instruct-Q4_0.gguf",
            downloadUrl = "https://huggingface.co/LiquidAI/LFM2.5-1.2B-Instruct-GGUF/resolve/main/LFM2.5-1.2B-Instruct-Q4_0.gguf",
            license = "LFM Open License v1.0",
            totalParams = "1.2B híbrido",
            activeParams = "1.2B",
            quantization = "Q4_0 (663 MB)",
            expectedSizeBytes = 695_751_488L,
            expectedSha256 = "2ea801949d760cdf1a2cc04a54262c22c3c0c54f0769d57760c9adeb0e59233f",
            architecture = "lfm2",
            isCommunityUncensored = false,
            provenanceNotes = "Ultra-ligero de Liquid AI (663 MB), descarga en segundos y responde al instante con mínimo consumo térmico."
        ),
        ModelEntry(
            id = "llama-3.2-1b-official-q4_0",
            displayName = "Llama-3.2-1B-Instruct Oficial (Q4_0 · 100% NPU Hexagon v75)",
            repoId = "bartowski/Llama-3.2-1B-Instruct-GGUF",
            fileName = "Llama-3.2-1B-Instruct-Q4_0.gguf",
            downloadUrl = "https://huggingface.co/bartowski/Llama-3.2-1B-Instruct-GGUF/resolve/main/Llama-3.2-1B-Instruct-Q4_0.gguf",
            license = "Llama 3.2 Community License",
            totalParams = "1.2B denso",
            activeParams = "1.2B",
            quantization = "Q4_0 (737 MB · nativo HTP)",
            expectedSizeBytes = 773_025_920L,
            expectedSha256 = "fa0390e7c043f89ae1847bd6682d748041a99d4ef3de0e0b27d33b6af97a8be8",
            architecture = "llama",
            isCommunityUncensored = false,
            provenanceNotes = "737 MB en Q4_0 nativo HTP: acelerado en Hexagon NPU v75 muy por debajo del tope de 1.50 GiB DMA-BUF."
        ),
        ModelEntry(
            id = "gemma-3-1b-it-q4_0",
            displayName = "Gemma 3 1B-IT Oficial (Q4_0 · 100% NPU Hexagon v75)",
            repoId = "unsloth/gemma-3-1b-it-GGUF",
            fileName = "gemma-3-1b-it-Q4_0.gguf",
            downloadUrl = "https://huggingface.co/unsloth/gemma-3-1b-it-GGUF/resolve/main/gemma-3-1b-it-Q4_0.gguf",
            license = "Gemma Terms of Use",
            totalParams = "1.0B denso",
            activeParams = "1.0B",
            quantization = "Q4_0 (688 MB · nativo HTP)",
            expectedSizeBytes = 721_918_496L,
            expectedSha256 = "27ee88e03be02e9ba73def9a819d570d8ad73716e50769e87f374ae394b0276e",
            architecture = "gemma3",
            isCommunityUncensored = false,
            provenanceNotes = "Google Gemma 3 1B en Q4_0 (688 MB), ideal para respuestas instantáneas en NPU Hexagon v75."
        ),
        ModelEntry(
            id = "qwen3-0.6b-q4_0",
            displayName = "Qwen3-0.6B Oficial (Q4_0 · Referencia NPU Hexagon v75)",
            repoId = "unsloth/Qwen3-0.6B-GGUF",
            fileName = "Qwen3-0.6B-Q4_0.gguf",
            downloadUrl = "https://huggingface.co/unsloth/Qwen3-0.6B-GGUF/resolve/main/Qwen3-0.6B-Q4_0.gguf",
            license = "Apache-2.0",
            totalParams = "0.6B denso",
            activeParams = "0.6B",
            quantization = "Q4_0 (364 MB · 100% Hexagon NPU v75)",
            expectedSizeBytes = 382_200_000L,
            expectedSha256 = "33bcc57074ec7b6eada5a90651ee546ec0c2b271002c22baf9f1b2dd1e8f75cb",
            architecture = "qwen3",
            isCommunityUncensored = false,
            provenanceNotes = "Referencia ultrarrápida verificada: 3,648 tok/s prefill · 92.35 tok/s decode en Hexagon NPU v75 (~788 MB DMA-BUF)."
        ),

        // === TIER 4: Traducción, Código y Especialistas ligeros (Snapdragon 8 Gen 3) ===
        ModelEntry(
            id = "translategemma-4b-it-q4_k_m",
            displayName = "TranslateGemma 4B IT (Q4_K_M · Traducción)",
            repoId = "mradermacher/translategemma-4b-it-GGUF",
            fileName = "translategemma-4b-it.Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/mradermacher/translategemma-4b-it-GGUF/resolve/main/translategemma-4b-it.Q4_K_M.gguf",
            license = "Gemma License",
            totalParams = "4B Traducción (55+ idiomas)",
            activeParams = "4B",
            quantization = "Q4_K_M (2.32 GiB)",
            expectedSizeBytes = 2_489_909_760L,
            architecture = "gemma3",
            isCommunityUncensored = false,
            provenanceNotes = "Especialista de Google Gemma 3 en traducción multilingüe ultrarrápida (ideal para Traductor del reloj).",
            categoryTags = listOf("Traducción")
        ),
        ModelEntry(
            id = "qwen25-coder-1.5b-q4_k_m",
            displayName = "Qwen2.5-Coder 1.5B Instruct (Q4_K_M · Código NPU)",
            repoId = "Qwen/Qwen2.5-Coder-1.5B-Instruct-GGUF",
            fileName = "qwen2.5-coder-1.5b-instruct-q4_k_m.gguf",
            downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-Coder-1.5B-Instruct-GGUF/resolve/main/qwen2.5-coder-1.5b-instruct-q4_k_m.gguf",
            license = "Apache-2.0",
            totalParams = "1.5B Código",
            activeParams = "1.5B",
            quantization = "Q4_K_M (1.04 GiB · NPU v75)",
            expectedSizeBytes = 1_117_320_768L,
            architecture = "qwen2",
            isCommunityUncensored = false,
            provenanceNotes = "Asistente de programación ultrarrápido de Qwen (Python, JS, Kotlin, HTML, SQL) apto para Hexagon NPU.",
            categoryTags = listOf("Código")
        ),
        ModelEntry(
            id = "qwen25-coder-3b-q4_k_m",
            displayName = "Qwen2.5-Coder 3B Instruct (Q4_K_M · Código)",
            repoId = "Qwen/Qwen2.5-Coder-3B-Instruct-GGUF",
            fileName = "qwen2.5-coder-3b-instruct-q4_k_m.gguf",
            downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-Coder-3B-Instruct-GGUF/resolve/main/qwen2.5-coder-3b-instruct-q4_k_m.gguf",
            license = "Apache-2.0",
            totalParams = "3B Código",
            activeParams = "3B",
            quantization = "Q4_K_M (1.96 GiB)",
            expectedSizeBytes = 2_104_932_800L,
            architecture = "qwen2",
            isCommunityUncensored = false,
            provenanceNotes = "Equilibrio perfecto velocidad/calidad para generar y depurar código en MIX Fold 4.",
            categoryTags = listOf("Código")
        ),
        ModelEntry(
            id = "jan-v1-4b-q4_k_m",
            displayName = "Jan-v1 4B (Q4_K_M · Agente Ligero)",
            repoId = "janhq/Jan-v1-4B-GGUF",
            fileName = "Jan-v1-4B-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/janhq/Jan-v1-4B-GGUF/resolve/main/Jan-v1-4B-Q4_K_M.gguf",
            license = "Apache-2.0",
            totalParams = "4B Agente / Chat",
            activeParams = "4B",
            quantization = "Q4_K_M (2.33 GiB)",
            expectedSizeBytes = 2_497_281_632L,
            architecture = "qwen3",
            isCommunityUncensored = false,
            provenanceNotes = "Modelo oficial de Jan HQ optimizado para razonamiento y tareas locales en dispositivos de 16 GB RAM.",
            categoryTags = listOf("Razonamiento")
        ),
        ModelEntry(
            id = "nvidia-nemotron-mini-4b-q4_k_m",
            displayName = "NVIDIA Nemotron-Mini 4B Instruct (Q4_K_M)",
            repoId = "bartowski/Nemotron-Mini-4B-Instruct-GGUF",
            fileName = "Nemotron-Mini-4B-Instruct-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/Nemotron-Mini-4B-Instruct-GGUF/resolve/main/Nemotron-Mini-4B-Instruct-Q4_K_M.gguf",
            license = "NVIDIA Open Model License",
            totalParams = "4B denso (NVIDIA)",
            activeParams = "4B",
            quantization = "Q4_K_M (2.51 GiB)",
            expectedSizeBytes = 2_697_387_072L,
            architecture = "nemotron",
            isCommunityUncensored = false,
            provenanceNotes = "Modelo compacto de NVIDIA podado y destilado para baja latencia en edge y dispositivos móviles."
        ),
        ModelEntry(
            id = "unsloth-gemma3-4b-it-q4_k_m",
            displayName = "Unsloth Gemma 3 4B IT (Q4_K_M · Multilingüe)",
            repoId = "unsloth/gemma-3-4b-it-GGUF",
            fileName = "gemma-3-4b-it-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/unsloth/gemma-3-4b-it-GGUF/resolve/main/gemma-3-4b-it-Q4_K_M.gguf",
            license = "Gemma License",
            totalParams = "4B denso (128K ctx)",
            activeParams = "4B",
            quantization = "Q4_K_M (2.32 GiB · Unsloth)",
            expectedSizeBytes = 2_489_894_016L,
            architecture = "gemma3",
            isCommunityUncensored = false,
            provenanceNotes = "Cuantización oficial de Unsloth de Google Gemma 3 4B con gran español y contexto largo.",
            categoryTags = listOf("Traducción", "Visión")
        ),
        ModelEntry(
            id = "unsloth-phi4-mini-q4_k_m",
            displayName = "Microsoft Phi-4 Mini Instruct (Q4_K_M · Agente/Web)",
            repoId = "unsloth/Phi-4-mini-instruct-GGUF",
            fileName = "Phi-4-mini-instruct-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/unsloth/Phi-4-mini-instruct-GGUF/resolve/main/Phi-4-mini-instruct-Q4_K_M.gguf",
            license = "MIT",
            totalParams = "3.8B Agente / Razonamiento",
            activeParams = "3.8B",
            quantization = "Q4_K_M (2.32 GiB · Unsloth)",
            expectedSizeBytes = 2_491_874_272L,
            architecture = "phi3",
            isCommunityUncensored = false,
            provenanceNotes = "Phi-4 Mini de Microsoft (MIT): ultrarrápido para razonamiento, funciones de navegador y herramientas locales.",
            categoryTags = listOf("Agente/Web", "Razonamiento", "Código")
        ),
        ModelEntry(
            id = "unsloth-gemma4-e2b-it-q4_k_m",
            displayName = "Gemma 4 E2B IT Ultracompacto (Q4_K_M · Visión/Agente)",
            repoId = "unsloth/gemma-4-E2B-it-GGUF",
            fileName = "gemma-4-E2B-it-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/unsloth/gemma-4-E2B-it-GGUF/resolve/main/gemma-4-E2B-it-Q4_K_M.gguf",
            license = "Gemma License",
            totalParams = "Gemma 4 E2B Multimodal",
            activeParams = "2.3B efectivo",
            quantization = "Q4_K_M (2.89 GiB · Unsloth)",
            expectedSizeBytes = 3_106_738_272L,
            architecture = "gemma4",
            isCommunityUncensored = false,
            provenanceNotes = "Gemma 4 edge ultracompacto de Google: visión, infografías, texto y navegación ligera en móviles Android.",
            categoryTags = listOf("Visión", "Agente/Web")
        ),
        ModelEntry(
            id = "unsloth-gemma4-e4b-it-q4_k_m",
            displayName = "Gemma 4 E4B IT Multimodal (Q4_K_M · Visión)",
            repoId = "unsloth/gemma-4-E4B-it-GGUF",
            fileName = "gemma-4-E4B-it-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/unsloth/gemma-4-E4B-it-GGUF/resolve/main/gemma-4-E4B-it-Q4_K_M.gguf",
            license = "Gemma License",
            totalParams = "Gemma 4 E4B Multimodal",
            activeParams = "4.5B efectivo",
            quantization = "Q4_K_M (4.64 GiB · Unsloth)",
            expectedSizeBytes = 4_977_171_584L,
            architecture = "gemma4",
            isCommunityUncensored = false,
            provenanceNotes = "Gemma 4 E4B de Google cuantizado por Unsloth: gran capacidad multimodal, infografías y razonamiento.",
            categoryTags = listOf("Visión", "Razonamiento")
        ),
        ModelEntry(
            id = "unsloth-gemma3-12b-it-q4_0",
            displayName = "Gemma 3/4 12B IT Ultracompacto (Q4_0 · Visión/Pro)",
            repoId = "unsloth/gemma-3-12b-it-GGUF",
            fileName = "gemma-3-12b-it-Q4_0.gguf",
            downloadUrl = "https://huggingface.co/unsloth/gemma-3-12b-it-GGUF/resolve/main/gemma-3-12b-it-Q4_0.gguf",
            license = "Gemma License",
            totalParams = "12B Multimodal (128K ctx)",
            activeParams = "12B",
            quantization = "Q4_0 (6.43 GiB · Ultracompacto)",
            expectedSizeBytes = 6_909_282_656L,
            architecture = "gemma3",
            isCommunityUncensored = false,
            provenanceNotes = "Gemma 12B ultracompacto en Q4_0 (6.43 GiB): cabe holgado en dispositivos Android de 12–16 GB RAM.",
            categoryTags = listOf("Visión", "Traducción")
        ),
        ModelEntry(
            id = "lily-cybersecurity-7b-q4_k_m",
            displayName = "Lily-Cybersecurity 7B v0.2 (Q4_K_M · Ciberseguridad/IT)",
            repoId = "mradermacher/Lily-Cybersecurity-7B-v0.2-GGUF",
            fileName = "Lily-Cybersecurity-7B-v0.2.Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/mradermacher/Lily-Cybersecurity-7B-v0.2-GGUF/resolve/main/Lily-Cybersecurity-7B-v0.2.Q4_K_M.gguf",
            license = "Apache-2.0",
            totalParams = "7B Ciberseguridad / Pentesting / IT",
            activeParams = "7B",
            quantization = "Q4_K_M (4.07 GiB)",
            expectedSizeBytes = 4_368_440_928L,
            architecture = "mistral",
            isCommunityUncensored = true,
            provenanceNotes = "Especialista compacto en ciberseguridad, auditoría IT, redes, Linux, análisis de vulnerabilidades y hardening.",
            categoryTags = listOf("Ciberseguridad", "Código")
        ),
        ModelEntry(
            id = "smolvlm-500m-instruct-q8_0",
            displayName = "SmolVLM 500M Instruct (Q8_0 · Visión NPU)",
            repoId = "ggml-org/SmolVLM-500M-Instruct-GGUF",
            fileName = "SmolVLM-500M-Instruct-Q8_0.gguf",
            downloadUrl = "https://huggingface.co/ggml-org/SmolVLM-500M-Instruct-GGUF/resolve/main/SmolVLM-500M-Instruct-Q8_0.gguf",
            license = "Apache-2.0",
            totalParams = "500M Visión / Infografías",
            activeParams = "500M",
            quantization = "Q8_0 (416 MB · Ultraligero)",
            expectedSizeBytes = 436_806_912L,
            architecture = "llama",
            isCommunityUncensored = false,
            provenanceNotes = "Modelo de visión ultraligero de Hugging Face (416 MB) para analizar capturas, fotos e infografías en cualquier Android.",
            categoryTags = listOf("Visión")
        )
    )

    // Biblioteca extendida de 28 modelos adicionales verificados (SHA-256 reales de Hugging Face)
    // optimizados para Snapdragon 8 Gen 3 + HyperOS 3 (<= 4.7 GiB, Q4_0 / Q4_K_M rápidos).
    val extendedLibrary: List<ModelEntry> = listOf(
        // --- NPU Hexagon v75 (<= 1.25 GB) ---
        ModelEntry(
            id = "dolphin3-llama32-1b-q4_0",
            displayName = "Dolphin 3.0 Llama-3.2 1B Uncensored (Q4_0 · NPU v75)",
            repoId = "bartowski/Dolphin3.0-Llama3.2-1B-GGUF",
            fileName = "Dolphin3.0-Llama3.2-1B-Q4_0.gguf",
            downloadUrl = "https://huggingface.co/bartowski/Dolphin3.0-Llama3.2-1B-GGUF/resolve/main/Dolphin3.0-Llama3.2-1B-Q4_0.gguf",
            license = "Llama 3.2 Community License (Eric Hartford Dolphin 3.0)",
            totalParams = "1.2B denso",
            activeParams = "1.2B",
            quantization = "Q4_0 (737 MB · nativo HTP)",
            expectedSizeBytes = 773_028_896L,
            expectedSha256 = "a4548befa7ea666fedabc7fa5f6ff66ddd6071f26c7fb1e086a5a35aeab9bc5e",
            architecture = "llama",
            isCommunityUncensored = true,
            provenanceNotes = "Dolphin 3.0 uncensored en 737 MB Q4_0: corre 100% en Hexagon NPU v75 bajo 1.50 GiB DMA-BUF."
        ),
        ModelEntry(
            id = "llama32-1b-abliterated-q4_k_m",
            displayName = "Llama-3.2-1B-Instruct Abliterated (Q4_K_M · NPU v75)",
            repoId = "mradermacher/Llama-3.2-1B-Instruct-abliterated-GGUF",
            fileName = "Llama-3.2-1B-Instruct-abliterated.Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/mradermacher/Llama-3.2-1B-Instruct-abliterated-GGUF/resolve/main/Llama-3.2-1B-Instruct-abliterated.Q4_K_M.gguf",
            license = "Llama 3.2 Community License",
            totalParams = "1.2B denso",
            activeParams = "1.2B",
            quantization = "Q4_K_M (911 MB · nativo HTP)",
            expectedSizeBytes = 955_445_792L,
            expectedSha256 = "68336c25367576f49b29f01ee9034658b51bbded6a7f215e934d997de96301e0",
            architecture = "llama",
            isCommunityUncensored = true,
            provenanceNotes = "Llama 3.2 1B abliterated (911 MB), entra holgado en Hexagon NPU v75."
        ),
        ModelEntry(
            id = "qwen25-1.5b-abliterated-q4_k_m",
            displayName = "Qwen2.5-1.5B-Instruct Abliterated (Q4_K_M · NPU v75)",
            repoId = "mradermacher/Qwen2.5-1.5B-Instruct-abliterated-GGUF",
            fileName = "Qwen2.5-1.5B-Instruct-abliterated.Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/mradermacher/Qwen2.5-1.5B-Instruct-abliterated-GGUF/resolve/main/Qwen2.5-1.5B-Instruct-abliterated.Q4_K_M.gguf",
            license = "Apache-2.0",
            totalParams = "1.5B denso",
            activeParams = "1.5B",
            quantization = "Q4_K_M (940 MB · nativo HTP)",
            expectedSizeBytes = 986_049_088L,
            expectedSha256 = "59aa9f44bde5349dbe292d7024d197db605f422b8baf65f3246a59abbde4e8e9",
            architecture = "qwen2",
            isCommunityUncensored = true,
            provenanceNotes = "Qwen2.5 1.5B abliterated en 940 MB: acelerado en Hexagon NPU v75 con respuestas muy rápidas en español."
        ),
        ModelEntry(
            id = "qwen3-0.6b-abliterated-q4_k_m",
            displayName = "Qwen3-0.6B Abliterated (Q4_K_M · Ultra-rápido NPU v75)",
            repoId = "mradermacher/Qwen3-0.6B-abliterated-GGUF",
            fileName = "Qwen3-0.6B-abliterated.Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/mradermacher/Qwen3-0.6B-abliterated-GGUF/resolve/main/Qwen3-0.6B-abliterated.Q4_K_M.gguf",
            license = "Apache-2.0",
            totalParams = "0.6B denso",
            activeParams = "0.6B",
            quantization = "Q4_K_M (378 MB · nativo HTP)",
            expectedSizeBytes = 396_704_896L,
            expectedSha256 = "405ecd904c83015cabaf2f30a8ecb52b5d71711752a78a363f7abad5fa1b5c97",
            architecture = "qwen3",
            isCommunityUncensored = true,
            provenanceNotes = "Versión abliterated de Qwen3-0.6B (378 MB) con latencia instantánea en Hexagon NPU v75."
        ),
        ModelEntry(
            id = "qwen25-1.5b-official-q4_0",
            displayName = "Qwen2.5-1.5B-Instruct Oficial (Q4_0 · NPU v75)",
            repoId = "bartowski/Qwen2.5-1.5B-Instruct-GGUF",
            fileName = "Qwen2.5-1.5B-Instruct-Q4_0.gguf",
            downloadUrl = "https://huggingface.co/bartowski/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/Qwen2.5-1.5B-Instruct-Q4_0.gguf",
            license = "Apache-2.0",
            totalParams = "1.5B denso",
            activeParams = "1.5B",
            quantization = "Q4_0 (894 MB · nativo HTP)",
            expectedSizeBytes = 937_535_744L,
            expectedSha256 = "a5ab77ebbd1d6d70250ff415339935bebac619b7acc508f71545f08231369dc1",
            architecture = "qwen2",
            isCommunityUncensored = false,
            provenanceNotes = "Oficial Qwen2.5 1.5B en Q4_0 nativo HTP (894 MB), muy equilibrado en NPU Hexagon."
        ),
        ModelEntry(
            id = "qwen25-coder-1.5b-q4_0",
            displayName = "Qwen2.5-Coder-1.5B-Instruct Oficial (Q4_0 · Código NPU)",
            repoId = "bartowski/Qwen2.5-Coder-1.5B-Instruct-GGUF",
            fileName = "Qwen2.5-Coder-1.5B-Instruct-Q4_0.gguf",
            downloadUrl = "https://huggingface.co/bartowski/Qwen2.5-Coder-1.5B-Instruct-GGUF/resolve/main/Qwen2.5-Coder-1.5B-Instruct-Q4_0.gguf",
            license = "Apache-2.0",
            totalParams = "1.5B código",
            activeParams = "1.5B",
            quantization = "Q4_0 (894 MB · nativo HTP)",
            expectedSizeBytes = 937_535_776L,
            expectedSha256 = "1165e56fbe4751906354a065e0d1d84e7db0352750929d6fe508fd0565f650a4",
            architecture = "qwen2",
            isCommunityUncensored = false,
            provenanceNotes = "Especialista en programación en solo 894 MB acelerado en Hexagon NPU v75."
        ),
        ModelEntry(
            id = "smollm2-1.7b-official-q4_0",
            displayName = "SmolLM2-1.7B-Instruct Oficial (Q4_0 · NPU v75)",
            repoId = "bartowski/SmolLM2-1.7B-Instruct-GGUF",
            fileName = "SmolLM2-1.7B-Instruct-Q4_0.gguf",
            downloadUrl = "https://huggingface.co/bartowski/SmolLM2-1.7B-Instruct-GGUF/resolve/main/SmolLM2-1.7B-Instruct-Q4_0.gguf",
            license = "Apache-2.0 (Hugging Face)",
            totalParams = "1.7B denso",
            activeParams = "1.7B",
            quantization = "Q4_0 (948 MB · nativo HTP)",
            expectedSizeBytes = 993_874_912L,
            expectedSha256 = "99b866e77adee858930244229afa833dbe3372a7bf122905ea506119c6911ae8",
            architecture = "llama",
            isCommunityUncensored = false,
            provenanceNotes = "Modelo on-device oficial de Hugging Face (948 MB Q4_0), 100% NPU Hexagon."
        ),

        // --- Compactos 1.5-3 GB (CPU ARMv9 i8mm, ~2.1-2.9 GB PSS) ---
        ModelEntry(
            id = "dolphin3-llama32-3b-q4_k_m",
            displayName = "Dolphin 3.0 Llama-3.2 3B Uncensored (Q4_K_M · Compacto)",
            repoId = "bartowski/Dolphin3.0-Llama3.2-3B-GGUF",
            fileName = "Dolphin3.0-Llama3.2-3B-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/Dolphin3.0-Llama3.2-3B-GGUF/resolve/main/Dolphin3.0-Llama3.2-3B-Q4_K_M.gguf",
            license = "Llama 3.2 Community License (Dolphin 3.0)",
            totalParams = "3.2B denso",
            activeParams = "3.2B",
            quantization = "Q4_K_M (1.88 GiB)",
            expectedSizeBytes = 2_019_382_400L,
            expectedSha256 = "5d6d02eeefa1ab5dbf23f97afdf5c2c95ad3d946dc3b6e9ab72e6c1637d54177",
            architecture = "llama",
            isCommunityUncensored = true,
            provenanceNotes = "Clásico Dolphin 3.0 sin censura en formato 3B compacto (1.88 GiB, ~2.2 GB PSS)."
        ),
        ModelEntry(
            id = "qwen35-4b-abliterated-q4_k_m",
            displayName = "Huihui Qwen3.5-4B Abliterated (Q4_K_M · Compacto)",
            repoId = "mradermacher/Huihui-Qwen3.5-4B-abliterated-GGUF",
            fileName = "Huihui-Qwen3.5-4B-abliterated.Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/mradermacher/Huihui-Qwen3.5-4B-abliterated-GGUF/resolve/main/Huihui-Qwen3.5-4B-abliterated.Q4_K_M.gguf",
            license = "Apache-2.0",
            totalParams = "4.0B denso",
            activeParams = "4.0B",
            quantization = "Q4_K_M (2.52 GiB)",
            expectedSizeBytes = 2_707_514_688L,
            expectedSha256 = "423f10b6ec2d99c3378143d7cd3b80eb4887b3ed92103103ac59173b404f4f7c",
            architecture = "qwen35",
            isCommunityUncensored = true,
            provenanceNotes = "Generación Qwen3.5 4B abliterated en 2.52 GiB: muy sólido en español con solo ~2.9 GB PSS."
        ),
        ModelEntry(
            id = "gemma3-4b-abliterated-q4_k_m",
            displayName = "Gemma 3 4B-IT Abliterated (Q4_K_M · Compacto)",
            repoId = "bartowski/mlabonne_gemma-3-4b-it-abliterated-GGUF",
            fileName = "mlabonne_gemma-3-4b-it-abliterated-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/mlabonne_gemma-3-4b-it-abliterated-GGUF/resolve/main/mlabonne_gemma-3-4b-it-abliterated-Q4_K_M.gguf",
            license = "Gemma Terms of Use",
            totalParams = "4.0B denso",
            activeParams = "4.0B",
            quantization = "Q4_K_M (2.32 GiB)",
            expectedSizeBytes = 2_489_894_304L,
            expectedSha256 = "1b18347ba3e998aa2fd4e21172369daa2f772aa0a228e3ed9136378346ccf3b7",
            architecture = "gemma3",
            isCommunityUncensored = true,
            provenanceNotes = "Gemma 3 4B abliterated por mlabonne (2.32 GiB), muy natural redactando en español."
        ),
        ModelEntry(
            id = "phi4-mini-abliterated-q4_k_m",
            displayName = "Phi-4-Mini-Instruct Abliterated (Q4_K_M · Compacto)",
            repoId = "mradermacher/Phi-4-mini-instruct-abliterated-GGUF",
            fileName = "Phi-4-mini-instruct-abliterated.Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/mradermacher/Phi-4-mini-instruct-abliterated-GGUF/resolve/main/Phi-4-mini-instruct-abliterated.Q4_K_M.gguf",
            license = "MIT",
            totalParams = "3.8B denso",
            activeParams = "3.8B",
            quantization = "Q4_K_M (2.32 GiB)",
            expectedSizeBytes = 2_491_875_424L,
            expectedSha256 = "e3b3983f0a84d2966ad6563578affaa89b6ba2543dfa77a99987cbd913906108",
            architecture = "phi3",
            isCommunityUncensored = true,
            provenanceNotes = "Microsoft Phi-4-Mini 3.8B abliterated (licencia MIT, 2.32 GiB), fuerte en lógica y código."
        ),
        ModelEntry(
            id = "qwen25-3b-abliterated-q4_k_m",
            displayName = "Qwen2.5-3B-Instruct Abliterated (Q4_K_M · Compacto)",
            repoId = "mradermacher/Qwen2.5-3B-Instruct-abliterated-GGUF",
            fileName = "Qwen2.5-3B-Instruct-Abliterated.Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/mradermacher/Qwen2.5-3B-Instruct-abliterated-GGUF/resolve/main/Qwen2.5-3B-Instruct-Abliterated.Q4_K_M.gguf",
            license = "Qwen Research License",
            totalParams = "3.1B denso",
            activeParams = "3.1B",
            quantization = "Q4_K_M (1.96 GiB)",
            expectedSizeBytes = 2_104_933_600L,
            expectedSha256 = "d0b449b22bc346ab75c63d91447e3a65e7735bbcbf102b5e008d8c75028cbb3f",
            architecture = "qwen2",
            isCommunityUncensored = true,
            provenanceNotes = "Muy ágil (1.96 GiB) con buen seguimiento de instrucciones sin rechazos."
        ),
        ModelEntry(
            id = "gemma3-4b-official-q4_k_m",
            displayName = "Gemma 3 4B-IT Oficial (Q4_K_M · Compacto)",
            repoId = "unsloth/gemma-3-4b-it-GGUF",
            fileName = "gemma-3-4b-it-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/unsloth/gemma-3-4b-it-GGUF/resolve/main/gemma-3-4b-it-Q4_K_M.gguf",
            license = "Gemma Terms of Use",
            totalParams = "4.0B denso",
            activeParams = "4.0B",
            quantization = "Q4_K_M (2.32 GiB)",
            expectedSizeBytes = 2_489_894_016L,
            expectedSha256 = "04a43a22e8d2003deda5acc262f68ec1005fa76c735a9962a8c77042a74a7d19",
            architecture = "gemma3",
            isCommunityUncensored = false,
            provenanceNotes = "Checkpoint oficial Google Gemma 3 4B-IT en Q4_K_M (2.32 GiB)."
        ),
        ModelEntry(
            id = "phi4-mini-official-q4_k_m",
            displayName = "Phi-4-Mini-Instruct Oficial (Q4_K_M · Compacto)",
            repoId = "unsloth/Phi-4-mini-instruct-GGUF",
            fileName = "Phi-4-mini-instruct-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/unsloth/Phi-4-mini-instruct-GGUF/resolve/main/Phi-4-mini-instruct-Q4_K_M.gguf",
            license = "MIT",
            totalParams = "3.8B denso",
            activeParams = "3.8B",
            quantization = "Q4_K_M (2.32 GiB)",
            expectedSizeBytes = 2_491_874_272L,
            expectedSha256 = "88c00229914083cd112853aab84ed51b87bdf6b9ce42f532d8c85c7c63b1730a",
            architecture = "phi3",
            isCommunityUncensored = false,
            provenanceNotes = "Microsoft Phi-4-Mini oficial (MIT, 2.32 GiB), excelente en razonamiento técnico."
        ),
        ModelEntry(
            id = "qwen25-3b-official-q4_k_m",
            displayName = "Qwen2.5-3B-Instruct Oficial (Q4_K_M · Compacto)",
            repoId = "bartowski/Qwen2.5-3B-Instruct-GGUF",
            fileName = "Qwen2.5-3B-Instruct-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/Qwen2.5-3B-Instruct-GGUF/resolve/main/Qwen2.5-3B-Instruct-Q4_K_M.gguf",
            license = "Qwen Research License",
            totalParams = "3.1B denso",
            activeParams = "3.1B",
            quantization = "Q4_K_M (1.80 GiB)",
            expectedSizeBytes = 1_929_903_264L,
            expectedSha256 = "9c9f56a391a3abbd5b89d0245bf6106081bcc3173119d4229235dd9d23253f94",
            architecture = "qwen2",
            isCommunityUncensored = false,
            provenanceNotes = "Checkpoint oficial ligero Qwen2.5 3B (1.80 GiB)."
        ),
        ModelEntry(
            id = "qwen25-coder-3b-official-q4_k_m",
            displayName = "Qwen2.5-Coder-3B-Instruct Oficial (Q4_K_M · Código)",
            repoId = "bartowski/Qwen2.5-Coder-3B-Instruct-GGUF",
            fileName = "Qwen2.5-Coder-3B-Instruct-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/Qwen2.5-Coder-3B-Instruct-GGUF/resolve/main/Qwen2.5-Coder-3B-Instruct-Q4_K_M.gguf",
            license = "Qwen Research License",
            totalParams = "3.1B código",
            activeParams = "3.1B",
            quantization = "Q4_K_M (1.80 GiB)",
            expectedSizeBytes = 1_929_903_360L,
            expectedSha256 = "3da3afe6cf5c674ac195803ea0dd6fee7e1c228c2105c1ce8c66890d1d4ab460",
            architecture = "qwen2",
            isCommunityUncensored = false,
            provenanceNotes = "Especialista en código compacto (1.80 GiB, ~2.1 GB PSS)."
        ),

        // --- Medianos 7B-8B solventes (4.0-4.7 GiB, ~4.5-5.3 GB PSS, muy holgados bajo 8.7 GB) ---
        ModelEntry(
            id = "dolphin3-llama31-8b-q4_k_m",
            displayName = "Dolphin 3.0 Llama-3.1 8B Uncensored (Q4_K_M · 8B)",
            repoId = "bartowski/Dolphin3.0-Llama3.1-8B-GGUF",
            fileName = "Dolphin3.0-Llama3.1-8B-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/Dolphin3.0-Llama3.1-8B-GGUF/resolve/main/Dolphin3.0-Llama3.1-8B-Q4_K_M.gguf",
            license = "Llama 3.1 Community License (Dolphin 3.0)",
            totalParams = "8.0B denso",
            activeParams = "8.0B",
            quantization = "Q4_K_M (4.58 GiB)",
            expectedSizeBytes = 4_920_749_472L,
            expectedSha256 = "268390e07edd407ad93ea21a868b7ae995b5950e01cad0db9e1802ae5049d405",
            architecture = "llama",
            isCommunityUncensored = true,
            provenanceNotes = "Referencia uncensored 8B (4.58 GiB, ~5.1 GB PSS con nuestro fix sin duplicación MMAP)."
        ),
        ModelEntry(
            id = "llama31-8b-lexi-uncensored-v2-q4_k_m",
            displayName = "Llama-3.1-8B Lexi Uncensored V2 (Q4_K_M · 8B)",
            repoId = "bartowski/Llama-3.1-8B-Lexi-Uncensored-V2-GGUF",
            fileName = "Llama-3.1-8B-Lexi-Uncensored-V2-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/Llama-3.1-8B-Lexi-Uncensored-V2-GGUF/resolve/main/Llama-3.1-8B-Lexi-Uncensored-V2-Q4_K_M.gguf",
            license = "Llama 3.1 Community License",
            totalParams = "8.0B denso",
            activeParams = "8.0B",
            quantization = "Q4_K_M (4.58 GiB)",
            expectedSizeBytes = 4_920_739_104L,
            expectedSha256 = "376ac398dc4542c4bd29b679b9f63f4988f0c032b327cadbe82909cd8eb12539",
            architecture = "llama",
            isCommunityUncensored = true,
            provenanceNotes = "Variante Lexi V2 muy popular por su coherencia y naturalidad sin filtros (4.58 GiB)."
        ),
        ModelEntry(
            id = "qwen3-8b-mlabonne-abliterated-q4_k_m",
            displayName = "Qwen3-8B Abliterated (mlabonne · Q4_K_M)",
            repoId = "bartowski/mlabonne_Qwen3-8B-abliterated-GGUF",
            fileName = "mlabonne_Qwen3-8B-abliterated-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/mlabonne_Qwen3-8B-abliterated-GGUF/resolve/main/mlabonne_Qwen3-8B-abliterated-Q4_K_M.gguf",
            license = "Apache-2.0",
            totalParams = "8.2B denso",
            activeParams = "8.2B",
            quantization = "Q4_K_M (4.68 GiB)",
            expectedSizeBytes = 5_027_784_288L,
            expectedSha256 = "361557e69ad101ee22b1baf427283b7ddcf81bc7532b8cee8ac2c6b4d1b81ead",
            architecture = "qwen3",
            isCommunityUncensored = true,
            provenanceNotes = "Qwen3-8B abliterated en Q4_K_M (4.68 GiB, ~5.2 GB PSS), excelente en español y razonamiento."
        ),
        ModelEntry(
            id = "huihui-qwen3-8b-abliterated-v2-q4_k_m",
            displayName = "Huihui Qwen3-8B Abliterated v2 (Q4_K_M)",
            repoId = "mradermacher/Huihui-Qwen3-8B-abliterated-v2-GGUF",
            fileName = "Huihui-Qwen3-8B-abliterated-v2.Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/mradermacher/Huihui-Qwen3-8B-abliterated-v2-GGUF/resolve/main/Huihui-Qwen3-8B-abliterated-v2.Q4_K_M.gguf",
            license = "Apache-2.0",
            totalParams = "8.2B denso",
            activeParams = "8.2B",
            quantization = "Q4_K_M (4.68 GiB)",
            expectedSizeBytes = 5_027_780_352L,
            expectedSha256 = "0bdba3b32d450374b3c404d9ad531703db139b33798149efc84e2bce45eedbb5",
            architecture = "qwen3",
            isCommunityUncensored = true,
            provenanceNotes = "Alternativa Huihui v2 sobre Qwen3-8B en Q4_K_M (4.68 GiB)."
        ),
        ModelEntry(
            id = "qwen25-7b-abliterated-v2-q4_k_m",
            displayName = "Qwen2.5-7B-Instruct Abliterated v2 (Q4_K_M)",
            repoId = "mradermacher/Qwen2.5-7B-Instruct-abliterated-v2-GGUF",
            fileName = "Qwen2.5-7B-Instruct-abliterated-v2.Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/mradermacher/Qwen2.5-7B-Instruct-abliterated-v2-GGUF/resolve/main/Qwen2.5-7B-Instruct-abliterated-v2.Q4_K_M.gguf",
            license = "Apache-2.0",
            totalParams = "7.6B denso",
            activeParams = "7.6B",
            quantization = "Q4_K_M (4.36 GiB)",
            expectedSizeBytes = 4_683_074_560L,
            expectedSha256 = "f57a8677cadbf6b23d200eb233f6b099c513024da9d2527f2be7dd1c6fe48e18",
            architecture = "qwen2",
            isCommunityUncensored = true,
            provenanceNotes = "Muy probado y estable en 7B Q4_K_M (4.36 GiB, ~4.8 GB PSS)."
        ),
        ModelEntry(
            id = "dolphin293-mistral-7b-32k-q4_k_m",
            displayName = "Dolphin 2.9.3 Mistral-7B 32k Uncensored (Q4_K_M)",
            repoId = "mradermacher/Dolphin-2.9.3-Mistral-7B-32k-GGUF",
            fileName = "dolphin-2.9.3-mistral-7B-32k.Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/mradermacher/Dolphin-2.9.3-Mistral-7B-32k-GGUF/resolve/main/dolphin-2.9.3-mistral-7B-32k.Q4_K_M.gguf",
            license = "Apache-2.0",
            totalParams = "7.2B denso",
            activeParams = "7.2B",
            quantization = "Q4_K_M (4.07 GiB)",
            expectedSizeBytes = 4_372_823_488L,
            expectedSha256 = "aaa5ed234bdebe28bb486b95af935e2febc63704d61a6fb2e05949a7f540aee9",
            architecture = "llama",
            isCommunityUncensored = true,
            provenanceNotes = "Clásico Mistral 7B Dolphin sin censura (4.07 GiB, Apache-2.0)."
        ),
        ModelEntry(
            id = "deepseek-r1-qwen-7b-abliterated-q4_k_m",
            displayName = "DeepSeek-R1-Distill-Qwen-7B Abliterated (Q4_K_M)",
            repoId = "mradermacher/DeepSeek-R1-Distill-Qwen-7B-abliterated-GGUF",
            fileName = "DeepSeek-R1-Distill-Qwen-7B-abliterated.Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/mradermacher/DeepSeek-R1-Distill-Qwen-7B-abliterated-GGUF/resolve/main/DeepSeek-R1-Distill-Qwen-7B-abliterated.Q4_K_M.gguf",
            license = "MIT",
            totalParams = "7.6B razonamiento",
            activeParams = "7.6B",
            quantization = "Q4_K_M (4.36 GiB)",
            expectedSizeBytes = 4_683_074_112L,
            expectedSha256 = "ee6c09aaa4228e93668b3d139a94b6988068a6338417e4d519f0ea5c6b2923c2",
            architecture = "qwen2",
            isCommunityUncensored = true,
            provenanceNotes = "Destilación DeepSeek-R1 7B abliterated con razonamiento paso a paso (MIT, 4.36 GiB)."
        ),
        ModelEntry(
            id = "qwen3-8b-official-q4_k_m",
            displayName = "Qwen3-8B Oficial (Q4_K_M)",
            repoId = "unsloth/Qwen3-8B-GGUF",
            fileName = "Qwen3-8B-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/unsloth/Qwen3-8B-GGUF/resolve/main/Qwen3-8B-Q4_K_M.gguf",
            license = "Apache-2.0",
            totalParams = "8.2B denso",
            activeParams = "8.2B",
            quantization = "Q4_K_M (4.68 GiB)",
            expectedSizeBytes = 5_027_784_512L,
            expectedSha256 = "120307ba529eb2439d6c430d94104dabd578497bc7bfe7e322b5d9933b449bd4",
            architecture = "qwen3",
            isCommunityUncensored = false,
            provenanceNotes = "Checkpoint oficial Qwen3-8B (4.68 GiB), gran precisión general y soporte español."
        ),
        ModelEntry(
            id = "qwen25-7b-official-q4_k_m",
            displayName = "Qwen2.5-7B-Instruct Oficial (Q4_K_M)",
            repoId = "bartowski/Qwen2.5-7B-Instruct-GGUF",
            fileName = "Qwen2.5-7B-Instruct-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/Qwen2.5-7B-Instruct-GGUF/resolve/main/Qwen2.5-7B-Instruct-Q4_K_M.gguf",
            license = "Apache-2.0",
            totalParams = "7.6B denso",
            activeParams = "7.6B",
            quantization = "Q4_K_M (4.36 GiB)",
            expectedSizeBytes = 4_683_074_240L,
            expectedSha256 = "65b8fcd92af6b4fefa935c625d1ac27ea29dcb6ee14589c55a8f115ceaaa1423",
            architecture = "qwen2",
            isCommunityUncensored = false,
            provenanceNotes = "Oficial Qwen2.5-7B-Instruct en Q4_K_M (4.36 GiB)."
        ),
        ModelEntry(
            id = "qwen25-coder-7b-official-q4_k_m",
            displayName = "Qwen2.5-Coder-7B-Instruct Oficial (Q4_K_M · Código)",
            repoId = "bartowski/Qwen2.5-Coder-7B-Instruct-GGUF",
            fileName = "Qwen2.5-Coder-7B-Instruct-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/Qwen2.5-Coder-7B-Instruct-GGUF/resolve/main/Qwen2.5-Coder-7B-Instruct-Q4_K_M.gguf",
            license = "Apache-2.0",
            totalParams = "7.6B código",
            activeParams = "7.6B",
            quantization = "Q4_K_M (4.36 GiB)",
            expectedSizeBytes = 4_683_074_336L,
            expectedSha256 = "1664fccab734674a50763490a8c6931b70e3f2f8ec10031b54806d30e5f956b6",
            architecture = "qwen2",
            isCommunityUncensored = false,
            provenanceNotes = "Excelente modelo local de programación (4.36 GiB, ~4.8 GB PSS)."
        ),
        ModelEntry(
            id = "mistral-7b-v03-official-q4_k_m",
            displayName = "Mistral-7B-Instruct v0.3 Oficial (Q4_K_M)",
            repoId = "bartowski/Mistral-7B-Instruct-v0.3-GGUF",
            fileName = "Mistral-7B-Instruct-v0.3-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/Mistral-7B-Instruct-v0.3-GGUF/resolve/main/Mistral-7B-Instruct-v0.3-Q4_K_M.gguf",
            license = "Apache-2.0",
            totalParams = "7.2B denso",
            activeParams = "7.2B",
            quantization = "Q4_K_M (4.07 GiB)",
            expectedSizeBytes = 4_372_812_000L,
            expectedSha256 = "1270d22c0fbb3d092fb725d4d96c457b7b687a5f5a715abe1e818da303e562b6",
            architecture = "llama",
            isCommunityUncensored = false,
            provenanceNotes = "Referencia oficial Mistral 7B v0.3 (4.07 GiB, Apache-2.0)."
        ),
        ModelEntry(
            id = "deepseek-r1-qwen-7b-official-q4_k_m",
            displayName = "DeepSeek-R1-Distill-Qwen-7B Oficial (Q4_K_M)",
            repoId = "unsloth/DeepSeek-R1-Distill-Qwen-7B-GGUF",
            fileName = "DeepSeek-R1-Distill-Qwen-7B-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/unsloth/DeepSeek-R1-Distill-Qwen-7B-GGUF/resolve/main/DeepSeek-R1-Distill-Qwen-7B-Q4_K_M.gguf",
            license = "MIT",
            totalParams = "7.6B razonamiento",
            activeParams = "7.6B",
            quantization = "Q4_K_M (4.36 GiB)",
            expectedSizeBytes = 4_683_073_248L,
            expectedSha256 = "78272d8d32084548bd450394a560eb2d70de8232ab96a725769b1f9171235c1c",
            architecture = "qwen2",
            isCommunityUncensored = false,
            provenanceNotes = "Oficial DeepSeek-R1-Distill-Qwen-7B (MIT, 4.36 GiB).",
            categoryTags = listOf("Razonamiento")
        ),
        ModelEntry(
            id = "qwen25-coder-7b-q4_0",
            displayName = "Qwen2.5-Coder 7B Instruct (Q4_0 · Código Pro)",
            repoId = "bartowski/Qwen2.5-Coder-7B-Instruct-GGUF",
            fileName = "Qwen2.5-Coder-7B-Instruct-Q4_0.gguf",
            downloadUrl = "https://huggingface.co/bartowski/Qwen2.5-Coder-7B-Instruct-GGUF/resolve/main/Qwen2.5-Coder-7B-Instruct-Q4_0.gguf",
            license = "Apache-2.0",
            totalParams = "7.6B Código",
            activeParams = "7.6B",
            quantization = "Q4_0 (4.14 GiB)",
            expectedSizeBytes = 4_444_121_888L,
            architecture = "qwen2",
            isCommunityUncensored = false,
            provenanceNotes = "Referencia open-source 7B en programación (HTML/JS/Python/Kotlin/C++), archivo único GGUF.",
            categoryTags = listOf("Código")
        ),
        ModelEntry(
            id = "deepseek-coder-v2-lite-iq3_xs",
            displayName = "DeepSeek-Coder-V2-Lite 16B MoE (IQ3_XS · Código)",
            repoId = "bartowski/DeepSeek-Coder-V2-Lite-Instruct-GGUF",
            fileName = "DeepSeek-Coder-V2-Lite-Instruct-IQ3_XS.gguf",
            downloadUrl = "https://huggingface.co/bartowski/DeepSeek-Coder-V2-Lite-Instruct-GGUF/resolve/main/DeepSeek-Coder-V2-Lite-Instruct-IQ3_XS.gguf",
            license = "DeepSeek License",
            totalParams = "16B MoE Código",
            activeParams = "~2.4B/token",
            quantization = "IQ3_XS (6.63 GiB)",
            expectedSizeBytes = 7_122_857_728L,
            architecture = "deepseek2",
            isCommunityUncensored = false,
            provenanceNotes = "MoE especializado en código de DeepSeek con solo 2.4B activos por token (cabe holgado en 16 GB RAM).",
            categoryTags = listOf("Código", "MoE")
        ),
        ModelEntry(
            id = "translategemma-12b-it-q4_k_m",
            displayName = "TranslateGemma 12B IT (Q4_K_M · Traducción Pro)",
            repoId = "mradermacher/translategemma-12b-it-GGUF",
            fileName = "translategemma-12b-it.Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/mradermacher/translategemma-12b-it-GGUF/resolve/main/translategemma-12b-it.Q4_K_M.gguf",
            license = "Gemma License",
            totalParams = "12B Traducción Pro",
            activeParams = "12B",
            quantization = "Q4_K_M (6.80 GiB)",
            expectedSizeBytes = 7_300_794_112L,
            architecture = "gemma3",
            isCommunityUncensored = false,
            provenanceNotes = "Versión 12B de TranslateGemma para traducción literaria y técnica de máxima calidad en 16 GB RAM.",
            categoryTags = listOf("Traducción")
        ),
        ModelEntry(
            id = "nvidia-llama31-nemotron-nano-8b-q4_k_m",
            displayName = "NVIDIA Llama-3.1-Nemotron-Nano 8B (Q4_K_M)",
            repoId = "bartowski/nvidia_Llama-3.1-Nemotron-Nano-8B-v1-GGUF",
            fileName = "nvidia_Llama-3.1-Nemotron-Nano-8B-v1-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/nvidia_Llama-3.1-Nemotron-Nano-8B-v1-GGUF/resolve/main/nvidia_Llama-3.1-Nemotron-Nano-8B-v1-Q4_K_M.gguf",
            license = "NVIDIA Open Model License",
            totalParams = "8B Razonamiento / Código",
            activeParams = "8B",
            quantization = "Q4_K_M (4.58 GiB)",
            expectedSizeBytes = 4_920_736_864L,
            architecture = "llama",
            isCommunityUncensored = false,
            provenanceNotes = "NVIDIA Nemotron Nano 8B (familia Spark/Nemotron) con razonamiento avanzado y excelente seguimiento de instrucciones.",
            categoryTags = listOf("Razonamiento", "Código")
        ),
        ModelEntry(
            id = "unsloth-gemma3-1b-it-q4_0",
            displayName = "Unsloth Gemma 3 1B IT (Q4_0 · NPU v75)",
            repoId = "unsloth/gemma-3-1b-it-GGUF",
            fileName = "gemma-3-1b-it-Q4_0.gguf",
            downloadUrl = "https://huggingface.co/unsloth/gemma-3-1b-it-GGUF/resolve/main/gemma-3-1b-it-Q4_0.gguf",
            license = "Gemma License",
            totalParams = "1B denso (Unsloth)",
            activeParams = "1B",
            quantization = "Q4_0 (688 MB · NPU v75)",
            expectedSizeBytes = 721_918_496L,
            architecture = "gemma3",
            isCommunityUncensored = false,
            provenanceNotes = "Gemma 3 1B cuantizado por Unsloth en Q4_0: corre 100% en Hexagon NPU v75 a altísima velocidad."
        ),
        ModelEntry(
            id = "unsloth-qwen3-4b-q4_k_m",
            displayName = "Unsloth Qwen3-4B (Q4_K_M · Razonamiento)",
            repoId = "unsloth/Qwen3-4B-GGUF",
            fileName = "Qwen3-4B-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/unsloth/Qwen3-4B-GGUF/resolve/main/Qwen3-4B-Q4_K_M.gguf",
            license = "Apache-2.0",
            totalParams = "4B denso (Unsloth)",
            activeParams = "4B",
            quantization = "Q4_K_M (2.33 GiB)",
            expectedSizeBytes = 2_497_281_312L,
            architecture = "qwen3",
            isCommunityUncensored = false,
            provenanceNotes = "Cuantización Unsloth Dynamic de Qwen3-4B con modo pensamiento y código.",
            categoryTags = listOf("Razonamiento", "Código")
        ),
        ModelEntry(
            id = "unsloth-smollm3-3b-q4_k_m",
            displayName = "Unsloth SmolLM3 3B (Q4_K_M · Ultra Ligero)",
            repoId = "unsloth/SmolLM3-3B-GGUF",
            fileName = "SmolLM3-3B-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/unsloth/SmolLM3-3B-GGUF/resolve/main/SmolLM3-3B-Q4_K_M.gguf",
            license = "Apache-2.0",
            totalParams = "3B multilingüe (Unsloth)",
            activeParams = "3B",
            quantization = "Q4_K_M (1.78 GiB)",
            expectedSizeBytes = 1_915_306_528L,
            architecture = "llama",
            isCommunityUncensored = false,
            provenanceNotes = "SmolLM3 3B de Hugging Face cuantizado por Unsloth: muy rápido, 128K contexto y excelente español."
        ),
        ModelEntry(
            id = "jan-nano-4b-q4_k_m",
            displayName = "Jan-Nano 4B (Q4_K_M · Búsqueda / Agente)",
            repoId = "menlo/Jan-nano-gguf",
            fileName = "jan-nano-4b-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/menlo/Jan-nano-gguf/resolve/main/jan-nano-4b-Q4_K_M.gguf",
            license = "Apache-2.0",
            totalParams = "4B Agente (Menlo/Jan)",
            activeParams = "4B",
            quantization = "Q4_K_M (2.33 GiB)",
            expectedSizeBytes = 2_497_280_448L,
            architecture = "qwen3",
            isCommunityUncensored = false,
            provenanceNotes = "Jan-Nano 4B de Menlo/Jan optimizado para agentes locales, resúmenes y consultas rápidas.",
            categoryTags = listOf("Razonamiento")
        )
    )

    fun modelsDir(context: Context): File {
        val ext = context.getExternalFilesDir("models") ?: File(context.filesDir, "models")
        if (!ext.exists()) ext.mkdirs()
        return ext
    }

    private fun catalogFile(context: Context): File = File(context.filesDir, "model_catalog.json")

    fun loadAll(context: Context): List<ModelEntry> {
        val file = catalogFile(context)
        val saved: List<ModelEntry> = if (file.exists()) {
            runCatching { json.decodeFromString<List<ModelEntry>>(file.readText()) }.getOrDefault(emptyList())
        } else {
            emptyList()
        }

        val byId = saved.associateBy { it.id }.toMutableMap()
        val mDir = modelsDir(context)

        val merged = curatedDefaults.map { def ->
            val existing = byId.remove(def.id)
            val base = if (existing != null) {
                def.copy(
                    localPath = existing.localPath,
                    importedWithoutCopy = existing.importedWithoutCopy,
                    verifiedSha256 = existing.verifiedSha256,
                    isFavorite = existing.isFavorite
                )
            } else def
            if (base.localPath.isBlank()) {
                val candidate = File(mDir, base.fileName)
                if (candidate.exists() && candidate.length() > 1024L) {
                    base.copy(localPath = candidate.absolutePath)
                } else base
            } else base
        }.toMutableList()

        // Keep previously added extended-library models (even before download) and any extra downloaded models
        val extById = extendedLibrary.associateBy { it.id }
        byId.values.forEach { savedEntry ->
            val extDef = extById[savedEntry.id]
            if (extDef != null) {
                var refreshed = extDef.copy(
                    localPath = savedEntry.localPath,
                    importedWithoutCopy = savedEntry.importedWithoutCopy,
                    verifiedSha256 = savedEntry.verifiedSha256,
                    isFavorite = savedEntry.isFavorite
                )
                if (refreshed.localPath.isBlank()) {
                    val candidate = File(mDir, refreshed.fileName)
                    if (candidate.exists() && candidate.length() > 1024L) {
                        refreshed = refreshed.copy(localPath = candidate.absolutePath)
                    }
                }
                merged.add(refreshed)
            } else if (savedEntry.isDownloaded) {
                merged.add(savedEntry)
            }
        }

        // Discover any extra .gguf placed in models/ dir
        mDir.listFiles { f -> f.isFile && f.name.endsWith(".gguf", ignoreCase = true) }?.forEach { f ->
            if (merged.none { it.localPath == f.absolutePath || it.fileName == f.name }) {
                merged.add(
                    ModelEntry(
                        id = "local-${f.name.lowercase().replace(Regex("[^a-z0-9]+"), "-")}",
                        displayName = f.nameWithoutExtension,
                        repoId = "Local / ADB",
                        fileName = f.name,
                        downloadUrl = "",
                        license = "Verificar licencia en origen",
                        totalParams = "Ver metadatos GGUF al cargar",
                        activeParams = "—",
                        quantization = inferQuantFromName(f.name),
                        expectedSizeBytes = f.length(),
                        localPath = f.absolutePath,
                        importedWithoutCopy = true,
                        provenanceNotes = "Detectado localmente en ${f.parent}"
                    )
                )
            }
        }
        return merged
    }

    fun saveAll(context: Context, list: List<ModelEntry>) {
        catalogFile(context).writeText(json.encodeToString(list))
    }

    fun inferQuantFromName(name: String): String {
        val regex = Regex("(IQ[1-4]_[A-Z]+|Q[2-8]_K_[SML]|Q[2-8]_K|Q[458]_0|MXFP4|TQ1_0|BF16|F16)", RegexOption.IGNORE_CASE)
        return regex.find(name)?.value?.uppercase() ?: "GGUF"
    }

    /**
     * Auto-tags any catalog or locally-discovered GGUF model by name, repo, and metadata.
     */
    fun inferCategories(m: ModelEntry): Set<String> {
        val tags = m.categoryTags.toMutableSet()
        val hay = "${m.displayName} ${m.fileName} ${m.repoId} ${m.totalParams} ${m.provenanceNotes}".lowercase()
        if (hay.contains("translate") || hay.contains("traducción") || hay.contains("traducion")) {
            tags.add("Traducción")
        }
        if (hay.contains("coder") || hay.contains("código") || hay.contains("codigo") || hay.contains("codestral") || hay.contains("starcoder")) {
            tags.add("Código")
        }
        if (hay.contains("cyber") || hay.contains("sec") || hay.contains("pentest") || hay.contains("ciberseguridad")) {
            tags.add("Ciberseguridad")
        }
        if (hay.contains("vlm") || hay.contains("vision") || hay.contains("visión") || hay.contains("gemma-4") || hay.contains("gemma 4") || hay.contains("multimodal")) {
            tags.add("Visión")
        }
        if (hay.contains("agente") || hay.contains("jan-") || hay.contains("phi-4") || hay.contains("navegador")) {
            tags.add("Agente/Web")
        }
        if (hay.contains("deepseek-r1") || hay.contains("razonamiento") || hay.contains("thinking") || hay.contains("nemotron")) {
            tags.add("Razonamiento")
        }
        if (hay.contains("moe") || m.architecture in setOf("granitehybrid", "lfm2moe", "olmoe", "deepseek2")) {
            tags.add("MoE")
        }
        if (m.expectedSizeBytes in 1L..1_250_000_000L) {
            tags.add("NPU")
        }
        if (m.isCommunityUncensored || hay.contains("abliterated") || hay.contains("uncensored") || hay.contains("obliterated") || hay.contains("heretic") || hay.contains("dolphin")) {
            tags.add("Uncensored")
        }
        return tags
    }

    /**
     * Extracts matching model families / publishers for smart filter chips (Qwen, Gemma, DeepSeek, etc.).
     */
    fun inferFamilies(m: ModelEntry): Set<String> {
        val hay = "${m.displayName} ${m.fileName} ${m.repoId} ${m.architecture}".lowercase()
        val out = linkedSetOf<String>()
        if (hay.contains("qwen")) out.add("Qwen")
        if (hay.contains("gemma")) out.add("Gemma")
        if (hay.contains("deepseek")) out.add("DeepSeek")
        if (hay.contains("nvidia") || hay.contains("nemotron")) out.add("Nvidia")
        if (hay.contains("unsloth")) out.add("Unsloth")
        if (hay.contains("jan-") || hay.contains("janhq") || hay.contains("jan_nano") || hay.contains("jan-nano")) out.add("Jan")
        if (hay.contains("spark")) out.add("Spark")
        if (hay.contains("llama") || hay.contains("dolphin")) out.add("Llama")
        if (hay.contains("granite")) out.add("Granite")
        if (hay.contains("lfm")) out.add("LFM")
        if (hay.contains("mistral") || hay.contains("ministral")) out.add("Mistral")
        if (hay.contains("phi")) out.add("Phi")
        if (hay.contains("smollm")) out.add("SmolLM")
        return out
    }
}
