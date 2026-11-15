# MeditationPlayer

冥想音檔播放器透過「虛擬插入靜默」讓使用者在引導式冥想音檔的段落之間安排打坐留白，而不修改原始音檔。

## Language

**Original Timeline（原始時間軸）**:
原始音檔本身的未修改時間軸，從 0 到原始音檔總長。
_Avoid_: 音源時間、未插入時間

**Effective Timeline（有效時間軸）**:
將所有啟用中的 Gap 加入後，播放器實際呈現與輸出的總時間軸。
_Avoid_: 插入後時間軸、虛擬時間軸、合併時間軸

**Gap（插入點）**:
使用者於 Original Timeline 某個時間點設定的一段靜默留白，包含位置、長度與啟用狀態。
_Avoid_: 空白段、靜音區段、Pause

**Waveform Overview（波形全覽）**:
以 Original Timeline 完整呈現整首音檔振幅輪廓的 1x 波形檢視狀態。
_Avoid_: 縮圖波形、全曲波形

**Waveform Viewport（波形視窗）**:
使用者透過縮放與平移所檢視的 Original Timeline 局部連續區間。
_Avoid_: 縮放視窗、局部時間軸、裁剪區間
