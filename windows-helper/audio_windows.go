// Windows-Lautstärke über Core Audio (IAudioEndpointVolume), wie im PowerShell-Skript
package main

import (
	"fmt"
	"math"
	"runtime"
	"syscall"
	"unsafe"
)

var (
	clsidMMDeviceEnumerator = GUID{0xBCDE0395, 0xE52F, 0x467C, [8]byte{0x8E, 0x3D, 0xC4, 0x57, 0x92, 0x91, 0x69, 0x2E}}
	iidIMMDeviceEnumerator  = GUID{0xA95664D2, 0x9614, 0x4F35, [8]byte{0xA7, 0x46, 0xDE, 0x8D, 0xB6, 0x36, 0x17, 0xE6}}
	iidIAudioEndpointVolume = GUID{0x5CDF2C82, 0x841E, 0x4546, [8]byte{0x97, 0x22, 0x0C, 0xF7, 0x40, 0x78, 0x22, 0x9A}}
)

var (
	clsidPolicyConfig = GUID{0x870AF99C, 0x171D, 0x4F9E, [8]byte{0xAF, 0x0D, 0xE6, 0x3D, 0xF4, 0x0C, 0x2B, 0xC9}}
	iidIPolicyConfig  = GUID{0xF8679F50, 0x850A, 0x41CF, [8]byte{0x9C, 0x72, 0x43, 0x0F, 0x29, 0x02, 0x90, 0xC8}}
	// PKEY_Device_FriendlyName
	pkeyFriendlyName = propertyKey{GUID{0xA45C254E, 0xDF1C, 0x4EFD, [8]byte{0x80, 0x20, 0x67, 0xD1, 0x46, 0xA8, 0x50, 0xE0}}, 14}

	pCoTaskMemFree    = ole32.NewProc("CoTaskMemFree")
	pPropVariantClear = ole32.NewProc("PropVariantClear")
)

type propertyKey struct {
	fmtid GUID
	pid   uint32
}

type propVariant struct {
	vt   uint16
	r1   uint16
	r2   uint16
	r3   uint16
	val  uintptr
	val2 uintptr
}

const clsctxAll = 23

// Methoden-Nummern in den COM-Tabellen
const (
	mRelease                    = 2
	mGetDefaultAudioEndpoint    = 4 // IMMDeviceEnumerator
	mEnumAudioEndpoints         = 3 // IMMDeviceEnumerator
	mCollGetCount               = 3 // IMMDeviceCollection
	mCollItem                   = 4
	mOpenPropertyStore          = 4 // IMMDevice
	mGetId                      = 5
	mPropGetValue               = 5  // IPropertyStore
	mSetDefaultEndpoint         = 13 // IPolicyConfig (nicht offiziell dokumentiert, seit Windows 7 stabil)
	mActivate                   = 3  // IMMDevice
	mSetMasterVolumeLevelScalar = 7  // IAudioEndpointVolume
	mGetMasterVolumeLevelScalar = 9
	mSetMute                    = 14
	mGetMute                    = 15
)

func comCall(obj uintptr, method int, args ...uintptr) int32 {
	vtbl := *(*uintptr)(unsafe.Pointer(obj))
	fn := *(*uintptr)(unsafe.Pointer(vtbl + uintptr(method)*unsafe.Sizeof(uintptr(0))))
	r, _, _ := syscall.SyscallN(fn, append([]uintptr{obj}, args...)...)
	return int32(r)
}

func comRelease(obj uintptr) {
	if obj != 0 {
		comCall(obj, mRelease)
	}
}

func hrErr(what string, hr int32) error {
	switch uint32(hr) {
	case 0x80070490:
		return fmt.Errorf("kein Audio-Ausgabegerät gefunden")
	case 0x88890004:
		return fmt.Errorf("Audio-Gerät wurde entfernt")
	}
	return fmt.Errorf("%s fehlgeschlagen (0x%08X)", what, uint32(hr))
}

type winAudio struct {
	ch chan func()
	en uintptr // IMMDeviceEnumerator
}

func newWinAudio() *winAudio {
	a := &winAudio{ch: make(chan func())}
	go a.loop()
	return a
}

// alle COM-Aufrufe laufen in einem eigenen, festen Thread
func (a *winAudio) loop() {
	runtime.LockOSThread()
	pCoInitializeEx.Call(0, 0) // COINIT_MULTITHREADED
	for f := range a.ch {
		f()
	}
}

func (a *winAudio) do(f func() error) error {
	done := make(chan error, 1)
	a.ch <- func() {
		defer func() {
			if r := recover(); r != nil {
				done <- fmt.Errorf("interner Fehler: %v", r)
			}
		}()
		done <- f()
	}
	return <-done
}

// immer das aktuelle Standard-Ausgabegerät (z.B. auch nach Kopfhörer ein/aus)
func (a *winAudio) endpoint() (uintptr, error) {
	if a.en == 0 {
		var en uintptr
		r, _, _ := pCoCreateInstance.Call(uintptr(unsafe.Pointer(&clsidMMDeviceEnumerator)), 0, clsctxAll,
			uintptr(unsafe.Pointer(&iidIMMDeviceEnumerator)), uintptr(unsafe.Pointer(&en)))
		if int32(r) < 0 {
			return 0, hrErr("Audio-Dienst", int32(r))
		}
		a.en = en
	}
	var dev uintptr
	if hr := comCall(a.en, mGetDefaultAudioEndpoint, 0 /*eRender*/, 1 /*eMultimedia*/, uintptr(unsafe.Pointer(&dev))); hr < 0 {
		return 0, hrErr("Standard-Ausgabegerät", hr)
	}
	defer comRelease(dev)
	var vol uintptr
	if hr := comCall(dev, mActivate, uintptr(unsafe.Pointer(&iidIAudioEndpointVolume)), clsctxAll, 0, uintptr(unsafe.Pointer(&vol))); hr < 0 {
		return 0, hrErr("Lautstärkeregler", hr)
	}
	return vol, nil
}

func (a *winAudio) Get() (vol int, muted bool, err error) {
	err = a.do(func() error {
		ep, err := a.endpoint()
		if err != nil {
			return err
		}
		defer comRelease(ep)
		var f float32
		if hr := comCall(ep, mGetMasterVolumeLevelScalar, uintptr(unsafe.Pointer(&f))); hr < 0 {
			return hrErr("Lautstärke lesen", hr)
		}
		var m int32
		if hr := comCall(ep, mGetMute, uintptr(unsafe.Pointer(&m))); hr < 0 {
			return hrErr("Stumm lesen", hr)
		}
		vol = int(math.Round(float64(f) * 100))
		muted = m != 0
		return nil
	})
	return
}

func (a *winAudio) SetVolume(v int) error {
	return a.do(func() error {
		ep, err := a.endpoint()
		if err != nil {
			return err
		}
		defer comRelease(ep)
		f := float32(clamp(v)) / 100
		// float-Argument: Go legt die ersten 4 Argumente auch in die XMM-Register
		if hr := comCall(ep, mSetMasterVolumeLevelScalar, uintptr(math.Float32bits(f)), 0); hr < 0 {
			return hrErr("Lautstärke setzen", hr)
		}
		return nil
	})
}

func (a *winAudio) SetMute(m bool) error {
	return a.do(func() error {
		ep, err := a.endpoint()
		if err != nil {
			return err
		}
		defer comRelease(ep)
		var b uintptr
		if m {
			b = 1
		}
		if hr := comCall(ep, mSetMute, b, 0); hr < 0 {
			return hrErr("Stumm setzen", hr)
		}
		return nil
	})
}

// ---------- Ausgabegeräte ----------

type AudioDevice struct {
	ID   string
	Name string
}

func wstr(p uintptr) string {
	if p == 0 {
		return ""
	}
	var buf []uint16
	for i := uintptr(0); i < 4096; i++ {
		c := *(*uint16)(unsafe.Pointer(p + i*2))
		if c == 0 {
			break
		}
		buf = append(buf, c)
	}
	return syscall.UTF16ToString(buf)
}

func deviceID(dev uintptr) string {
	var p uintptr
	if comCall(dev, mGetId, uintptr(unsafe.Pointer(&p))) < 0 {
		return ""
	}
	defer pCoTaskMemFree.Call(p)
	return wstr(p)
}

func deviceName(dev uintptr) string {
	var store uintptr
	if comCall(dev, mOpenPropertyStore, 0 /*STGM_READ*/, uintptr(unsafe.Pointer(&store))) < 0 {
		return ""
	}
	defer comRelease(store)
	var pv propVariant
	if comCall(store, mPropGetValue, uintptr(unsafe.Pointer(&pkeyFriendlyName)), uintptr(unsafe.Pointer(&pv))) < 0 {
		return ""
	}
	defer pPropVariantClear.Call(uintptr(unsafe.Pointer(&pv)))
	if pv.vt != 31 { // VT_LPWSTR
		return ""
	}
	return wstr(pv.val)
}

// Devices liefert alle aktiven Ausgabegeräte und die ID des aktuellen Standardgeräts
func (a *winAudio) Devices() (list []AudioDevice, defID string, err error) {
	err = a.do(func() error {
		if _, err := a.endpointRelease(); err != nil {
			return err
		}
		var coll uintptr
		if hr := comCall(a.en, mEnumAudioEndpoints, 0 /*eRender*/, 1 /*DEVICE_STATE_ACTIVE*/, uintptr(unsafe.Pointer(&coll))); hr < 0 {
			return hrErr("Geräteliste", hr)
		}
		defer comRelease(coll)
		var n uint32
		comCall(coll, mCollGetCount, uintptr(unsafe.Pointer(&n)))
		for i := uint32(0); i < n; i++ {
			var dev uintptr
			if comCall(coll, mCollItem, uintptr(i), uintptr(unsafe.Pointer(&dev))) < 0 {
				continue
			}
			list = append(list, AudioDevice{ID: deviceID(dev), Name: deviceName(dev)})
			comRelease(dev)
		}
		var def uintptr
		if comCall(a.en, mGetDefaultAudioEndpoint, 0, 0 /*eConsole*/, uintptr(unsafe.Pointer(&def))) >= 0 {
			defID = deviceID(def)
			comRelease(def)
		}
		return nil
	})
	return
}

// endpointRelease stellt sicher, dass der Enumerator existiert
func (a *winAudio) endpointRelease() (bool, error) {
	ep, err := a.endpoint()
	if err != nil && a.en == 0 {
		return false, err
	}
	comRelease(ep)
	return true, nil
}

// SetDefault macht ein Gerät zum Standard-Ausgabegerät (für alle drei Rollen)
func (a *winAudio) SetDefault(id string) error {
	return a.do(func() error {
		var pc uintptr
		r, _, _ := pCoCreateInstance.Call(uintptr(unsafe.Pointer(&clsidPolicyConfig)), 0, clsctxAll,
			uintptr(unsafe.Pointer(&iidIPolicyConfig)), uintptr(unsafe.Pointer(&pc)))
		if int32(r) < 0 {
			return hrErr("Ausgabegerät umschalten", int32(r))
		}
		defer comRelease(pc)
		wid, _ := syscall.UTF16PtrFromString(id)
		for role := uintptr(0); role < 3; role++ { // eConsole, eMultimedia, eCommunications
			if hr := comCall(pc, mSetDefaultEndpoint, uintptr(unsafe.Pointer(wid)), role); hr < 0 {
				return hrErr("Ausgabegerät umschalten", hr)
			}
		}
		return nil
	})
}
