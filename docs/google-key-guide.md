# Google key banane ki guide

Yeh key app mein asli Google Maps aur Google search chalu karti hai. Iske bina bhi app free OpenStreetMap par poori chalti hai, isliye koi jaldi nahi hai.

## Shuru karne se pehle

- **Payment method dena padega.** Card check karne ke liye Google chhota sa hold laga sakta hai. Woh charge nahi hota aur kuch din mein hat jaata hai.
- **Pehchaan verify karni hogi.** Billing address India ka ho toh account banane ke 30 din ke andar yeh zaroori hai, warna Google account suspend kar sakta hai. Do tareeke hain:
  - ek ID (PAN, passport, driving licence ya voter ID) aur ek address proof (pichhle 60 din ka bijli ya phone bill, ya address wali ID), ya
  - DigiLocker se Aadhaar.
- **UPI mat chunein.** UPI ke liye Google pehle ₹500 se ₹1000 jama karwata hai. Card ke liye unke docs mein aisi koi shart nahi likhi.
- **Pehle 90 din Free Trial hota hai** (agar aapne pehle kabhi Google Cloud ka paid account nahi banaya). Is dauraan paisa nahi katta. 90 din baad "Activate" na karein toh key band ho jaati hai, aur app khud OpenStreetMap par chali jaati hai.
- **Activate karne ke baad** free limit se upar ka use paid hota hai. Isliye step 6 wala daily cap zaroori hai.
- Apna personal Google account use karein, company wala nahi.

## Yeh do cheezein copy karni hongi

| | |
|---|---|
| Package name | `app.stationalarm` |
| SHA-1 | `ED:E8:10:E2:87:8F:CD:E4:8D:35:8B:D9:3E:96:B7:75:33:36:AD:E8` |

## Steps

### 1. Project banayein
1. https://console.cloud.google.com/projectselector2/home/dashboard kholein aur sign in karein.
2. **Create Project** dabayein. Naam kuch bhi rakh sakte hain, jaise `station-alarm`.

### 2. Billing jodein
1. https://console.cloud.google.com/projectselector/billing kholein aur apna project chunein.
2. Billing account nahi hai toh **Manage Billing Accounts**, phir **Create account**.
3. Country **India** aur account type **Individual** chunein. Yeh dono baad mein badle nahi ja sakte.
4. Card ki details bharein aur **Submit and enable billing** dabayein.
5. Billing overview mein **Verify now** dikhe toh pehchaan verify kar dein.

### 3. Do API on karein
Dono link kholein, apna project chunein aur **Enable** dabayein. "Manage" likha dikhe toh woh pehle se on hai.
- Maps SDK for Android: https://console.cloud.google.com/apis/library/maps-android-backend.googleapis.com
- Places API (New): https://console.cloud.google.com/apis/library/places.googleapis.com

### 4. Key banayein
1. https://console.cloud.google.com/projectselector/google/maps-apis/credentials kholein.
2. **Create credentials**, phir **API key**.
3. **Select API restrictions** mein sirf **Maps SDK for Android** aur **Places API (New)** rehne dein.
4. **Create** dabayein.

### 5. Key ko sirf is app par lock karein
Isse key kisi aur ke haath lag bhi jaye toh uska use mushkil ho jaata hai.
1. Usi page par key ke naam par click karein.
2. **Key restrictions** mein **Set an application restriction**, phir **Android apps** chunein.
3. **+ Add** dabakar upar wala package name aur SHA-1 daalein.
4. **Save** dabayein.

### 6. Daily cap lagayein
Free Trial mein Google cap badalne nahi deta. Trial mein paisa bhi nahi katta, isliye tab iski zaroorat nahi. Jis din trial se paid mein jaayein (https://console.cloud.google.com/welcome par **Activate**), usi din yeh karein:

1. https://console.cloud.google.com/project/_/google/maps-apis/quotas kholein aur **Places API (New)** chunein.
2. In do lines par tick karke **Edit** se nayi value daalein, phir **Submit request**:

| Quota | Nayi value |
|---|---|
| `AutocompletePlacesRequest per day` | 300 |
| `GetPlaceRequest per day` | 100 |

Naam thode alag dikhein toh mujhe screenshot bhej dein. Itne cap par mahine mein zyada se zyada 9,300 aur 3,100 requests hongi, jo free limit ke andar hai. Cap poora hone par app us din ke liye OpenStreetMap par chali jaati hai.

Budget alert ke bharose na rahein. Woh sirf email bhejta hai, kharcha nahi rokta.

### 7. Key app mein daalein
1. `station-alarm` folder mein `local.properties` file kholein.
2. `GOOGLE_MAPS_API_KEY=` ke theek baad key paste karein, bina space aur bina quotes ke.
3. File save karke mujhe bata dein. Key chat mein bhejne ki zaroorat nahi.

## Sambhal kar rakhein

`station-alarm.jks` aur `local.properties` ki ek copy kahin aur bhi rakhein. Yeh kho gaye toh app ka naya version purane ke upar install nahi hoga. Purani app hatani padegi, aur step 5 mein naya SHA-1 daalna padega.

## Yeh jaankari kahan se hai

Google ke pages, 29 December 2026 ko dekhe gaye:
[key banana](https://developers.google.com/maps/documentation/android-sdk/get-api-key),
[key lock karna](https://developers.google.com/maps/api-security-best-practices),
[kharcha aur cap](https://developers.google.com/maps/billing-and-pricing/manage-costs),
[India ke rates](https://developers.google.com/maps/billing-and-pricing/pricing-india),
[billing account aur pehchaan](https://docs.cloud.google.com/billing/docs/how-to/create-billing-account),
[UPI](https://docs.cloud.google.com/billing/docs/resources/upi-payment-india),
[Free Trial](https://docs.cloud.google.com/free/docs/free-cloud-features).
Step 6 ke do quota naam Google ke docs mein nahi mile, woh ek doosri website se hain.
