/**
 * Pure MIDI 1.0 Parser + Pioneer DDJ-FLX4 / DDJ-200 Mapper (14-bit MSB/LSB CC + relative jog)
 * + Persistent MIDI Learn + Web MIDI API connector.
 */

export const MIDI_CONTROLS = [
  "PLAY_A", "PLAY_B", "CUE_A", "CUE_B", "SYNC_A", "SYNC_B",
  "CROSSFADER", "VOLUME_A", "VOLUME_B",
  "EQ_LOW_A", "EQ_MID_A", "EQ_HIGH_A",
  "EQ_LOW_B", "EQ_MID_B", "EQ_HIGH_B",
  "FILTER_A", "FILTER_B", "JOG_A", "JOG_B",
  "STEM_VOC_A", "STEM_DRM_A", "STEM_BAS_A", "STEM_MEL_A",
  "STEM_VOC_B", "STEM_DRM_B", "STEM_BAS_B", "STEM_MEL_B",
  "HOT_CUE_A_1", "HOT_CUE_A_2", "HOT_CUE_A_3", "HOT_CUE_A_4",
  "HOT_CUE_B_1", "HOT_CUE_B_2", "HOT_CUE_B_3", "HOT_CUE_B_4",
];

/** Parses a 2- or 3-byte MIDI 1.0 Uint8Array / Array message. */
export function parseMidiMessage(data) {
  if (!data || data.length < 2) return null;
  const status = data[0] & 0xff;
  if (status >= 0xf0) return null;
  const type = status & 0xf0;
  const channel = status & 0x0f;
  const d1 = data[1] & 0x7f;
  const d2 = data.length > 2 ? data[2] & 0x7f : 0;

  if (type === 0x90) {
    return d2 === 0 ? { type: "noteOff", channel, note: d1 } : { type: "noteOn", channel, note: d1, velocity: d2 };
  }
  if (type === 0x80) return { type: "noteOff", channel, note: d1 };
  if (type === 0xb0) return { type: "cc", channel, cc: d1, value: d2 };
  return null;
}

const DEFAULT_NOTES = {
  "0:11": "PLAY_A", "0:12": "CUE_A", "0:88": "SYNC_A",
  "0:60": "STEM_VOC_A", "0:61": "STEM_DRM_A", "0:62": "STEM_BAS_A", "0:63": "STEM_MEL_A",
  "0:0": "HOT_CUE_A_1", "0:1": "HOT_CUE_A_2", "0:2": "HOT_CUE_A_3", "0:3": "HOT_CUE_A_4",
  "1:11": "PLAY_B", "1:12": "CUE_B", "1:88": "SYNC_B",
  "1:60": "STEM_VOC_B", "1:61": "STEM_DRM_B", "1:62": "STEM_BAS_B", "1:63": "STEM_MEL_B",
  "1:0": "HOT_CUE_B_1", "1:1": "HOT_CUE_B_2", "1:2": "HOT_CUE_B_3", "1:3": "HOT_CUE_B_4",
};

const DEFAULT_CC_MSB = {
  "6:31": "CROSSFADER",
  "0:19": "VOLUME_A", "1:19": "VOLUME_B",
  "0:15": "EQ_LOW_A", "0:11": "EQ_MID_A", "0:7": "EQ_HIGH_A",
  "1:15": "EQ_LOW_B", "1:11": "EQ_MID_B", "1:7": "EQ_HIGH_B",
  "6:23": "FILTER_A", "6:24": "FILTER_B",
};

export class MidiMapper {
  constructor(storage = null, storageKey = "klipzu_web_midi_map_v1", preset = "flx4") {
    this.storage = storage;
    this.storageKey = storageKey;
    this.presetKey = `${storageKey}_preset`;
    this.preset = preset === "ddj200" ? "ddj200" : "flx4";
    this.custom = {};
    this.msbCache = new Map();
    this.learningControl = null;
    this.load();
  }

  setPreset(preset) {
    this.preset = preset === "ddj200" ? "ddj200" : "flx4";
    this.msbCache.clear();
    if (this.storage) {
      try {
        this.storage.setItem(this.presetKey, this.preset);
      } catch {
        // Storage quota or private mode
      }
    }
    return this.preset;
  }

  startLearn(control) {
    this.learningControl = control;
  }

  cancelLearn() {
    this.learningControl = null;
  }

  clearCustom() {
    this.custom = {};
    this.save();
  }

  load() {
    if (!this.storage) return;
    try {
      const raw = this.storage.getItem(this.storageKey);
      if (raw) this.custom = JSON.parse(raw) || {};
      const savedPreset = this.storage.getItem(this.presetKey);
      if (savedPreset === "ddj200" || savedPreset === "flx4") this.preset = savedPreset;
    } catch {
      this.custom = {};
    }
  }

  save() {
    if (!this.storage) return;
    try {
      this.storage.setItem(this.storageKey, JSON.stringify(this.custom));
    } catch {
      // Storage quota or private mode
    }
  }

  map(event) {
    if (!event || event.type === "noteOff") return null;

    // 1. Handle MIDI Learn capture
    if (this.learningControl) {
      const key = event.type === "noteOn" ? `n:${event.channel}:${event.note}` : `c:${event.channel}:${event.cc}`;
      this.custom[key] = this.learningControl;
      this.learningControl = null;
      this.save();
      return null;
    }

    // 2. NoteOn mapping
    if (event.type === "noteOn") {
      const customCtrl = this.custom[`n:${event.channel}:${event.note}`];
      const control = customCtrl || DEFAULT_NOTES[`${event.channel}:${event.note}`];
      return control ? { control, value: 1, relativeDelta: 0 } : null;
    }

    // 3. ControlChange mapping (custom -> relative jog -> 14-bit MSB/LSB [flx4] -> 7-bit)
    const { channel, cc, value } = event;
    const customCtrl = this.custom[`c:${channel}:${cc}`];
    if (customCtrl) {
      if (customCtrl === "JOG_A" || customCtrl === "JOG_B") {
        return { control: customCtrl, value: 0, relativeDelta: (value - 64) / 64 };
      }
      return { control: customCtrl, value: value / 127, relativeDelta: 0 };
    }

    // Relative jog wheels (Pioneer DDJ-FLX4 / DDJ-200 CC 33 & 34)
    if ((channel === 0 || channel === 1) && (cc === 33 || cc === 34)) {
      return { control: channel === 0 ? "JOG_A" : "JOG_B", value: 0, relativeDelta: (value - 64) / 64 };
    }

    // Primary CC (14-bit MSB on FLX4, direct 7-bit on DDJ-200 / Generic)
    const msbCtrl = DEFAULT_CC_MSB[`${channel}:${cc}`];
    if (msbCtrl) {
      if (this.preset === "flx4") this.msbCache.set(`${channel}:${cc}`, value);
      return { control: msbCtrl, value: value / 127, relativeDelta: 0 };
    }

    // 14-bit LSB companion (cc - 32) only active in FLX4 14-bit preset mode
    if (this.preset === "flx4" && cc >= 32 && cc <= 63) {
      const msbCc = cc - 32;
      const pairCtrl = DEFAULT_CC_MSB[`${channel}:${msbCc}`];
      if (pairCtrl) {
        const msb = this.msbCache.get(`${channel}:${msbCc}`);
        if (msb === undefined) return null; // suppress orphan LSB jitter
        const full14 = (msb << 7) | value;
        return { control: pairCtrl, value: full14 / 16383, relativeDelta: 0 };
      }
    }

    return null;
  }
}

export const MIDI_CONNECT_PROMPT = "USB MIDI: Connect Controller";
export const MIDI_TIMEOUT_MS = 1500;

export class WebMidiController {
  constructor(mapper, onAction, onStatus) {
    this.mapper = mapper;
    this.onAction = onAction;
    this.onStatus = onStatus;
    this.access = null;
  }

  async connect(timeoutMs = MIDI_TIMEOUT_MS) {
    if (typeof navigator === "undefined" || typeof navigator.requestMIDIAccess !== "function") {
      this.onStatus?.(null, MIDI_CONNECT_PROMPT);
      return false;
    }
    let timer = null;
    try {
      const requestPromise = Promise.resolve().then(() => navigator.requestMIDIAccess({ sysex: false }));
      const timeoutPromise = new Promise((_, reject) => {
        timer = setTimeout(() => reject(new Error("Web MIDI timeout")), timeoutMs);
      });
      this.access = await Promise.race([requestPromise, timeoutPromise]);
      if (!this.access || !this.access.inputs) {
        this.onStatus?.(null, MIDI_CONNECT_PROMPT);
        return false;
      }
      this.bindInputs();
      this.access.onstatechange = () => this.bindInputs();
      return true;
    } catch {
      this.onStatus?.(null, MIDI_CONNECT_PROMPT);
      return false;
    } finally {
      if (timer !== null) clearTimeout(timer);
    }
  }

  bindInputs() {
    if (!this.access || !this.access.inputs) {
      this.onStatus?.(null, MIDI_CONNECT_PROMPT);
      return;
    }
    const names = [];
    for (const input of this.access.inputs.values()) {
      names.push(input.name || "USB MIDI Controller");
      input.onmidimessage = (ev) => {
        const parsed = parseMidiMessage(ev.data);
        const action = this.mapper.map(parsed);
        if (action) this.onAction(action);
      };
    }
    this.onStatus?.(names[0] || null, names.length ? `Connected: ${names[0]}` : MIDI_CONNECT_PROMPT);
  }
}
