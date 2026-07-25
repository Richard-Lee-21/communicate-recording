package com.labours.communicaterecording.model

/**
 * 音频采集来源。明确区分：
 * - OEM_SYSTEM：系统/OEM 自动录音（如电话通话），应用绝不录制
 * - APP_MICROPHONE：应用通过麦克风录制（如现场沟通）
 * - NONE：无音频产物（如短信）
 */
enum class AudioCaptureOrigin {
    /** 音频由系统/OEM 自动产生，应用不得录制 */
    OEM_SYSTEM,
    /** 音频由应用通过麦克风录制 */
    APP_MICROPHONE,
    /** 无音频产物 */
    NONE,
}

/**
 * 沟通轮次类型。PHONE 和 SMS 独立于 ONSITE。
 *
 * 每个类型关联一个 [AudioCaptureOrigin]，不可变，编码了以下业务不变量：
 * - PHONE：音频由 OEM/系统自动录制，应用不得启动录音
 * - ONSITE：音频由应用麦克风录制
 * - SMS：无音频
 */
enum class CommunicationRoundType(val audioCaptureOrigin: AudioCaptureOrigin) {
    /** 电话沟通 — 音频来自 OEM/系统自动录音 */
    PHONE(AudioCaptureOrigin.OEM_SYSTEM),
    /** 短信沟通 — 无音频 */
    SMS(AudioCaptureOrigin.NONE),
    /** 上门/现场沟通 — 音频由应用麦克风录制 */
    ONSITE(AudioCaptureOrigin.APP_MICROPHONE);

    /** 是否为远程通信类型（电话或短信） */
    val isRemote: Boolean get() = this == PHONE || this == SMS

    /** 该类型是否产生音频产物（无论来源） */
    val hasAudio: Boolean get() = audioCaptureOrigin != AudioCaptureOrigin.NONE

    /** 应用是否应启动麦克风录制 */
    val appMustRecord: Boolean get() = audioCaptureOrigin == AudioCaptureOrigin.APP_MICROPHONE

    /** 应用是否绝不可启动录制（音频由系统产生） */
    val appMustNotRecord: Boolean get() = audioCaptureOrigin == AudioCaptureOrigin.OEM_SYSTEM

    /**
     * 该类型是否可以修改一个正在进行的现场（ONSITE）上下文。
     * 只有 ONSITE 类型本身可以修改；PHONE/SMS 事件不应改变 ONSITE 录音状态。
     */
    val canMutateOnsiteContext: Boolean get() = this == ONSITE
}
