param([ValidateRange(0,10000)][int]$SampleMilliseconds=0)
$ErrorActionPreference='Stop'
# Read-only Core Audio endpoints/meters. No device, volume or privacy settings are changed.
Add-Type -TypeDefinition @'
using System;
using System.Collections.Generic;
using System.Runtime.InteropServices;
using System.Threading;
namespace Mailuo.AudioCheck {
 [ComImport,Guid("BCDE0395-E52F-467C-8E3D-C4579291692E")]class EnumeratorClass {}
 [ComImport,Guid("A95664D2-9614-4F35-A746-DE8DB63617E6"),InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]interface Enumerator {
  [PreserveSig]int EnumAudioEndpoints(int flow,uint state,out IntPtr collection);
  [PreserveSig]int GetDefaultAudioEndpoint(int flow,int role,out Device endpoint);
 }
 [ComImport,Guid("D666063F-1587-4E43-81F1-B948E807363F"),InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]interface Device {
  [PreserveSig]int Activate(ref Guid iid,uint context,IntPtr parameters,[MarshalAs(UnmanagedType.IUnknown)]out object instance);
  [PreserveSig]int OpenPropertyStore(uint access,out Properties store);
  [PreserveSig]int GetId([MarshalAs(UnmanagedType.LPWStr)]out string id);
  [PreserveSig]int GetState(out uint state);
 }
 [StructLayout(LayoutKind.Sequential)]struct Key {public Guid format;public uint id;}
 [StructLayout(LayoutKind.Explicit,Size=24)]struct Variant {[FieldOffset(0)]public ushort type;[FieldOffset(8)]public IntPtr pointer;}
 [ComImport,Guid("886D8EEB-8CF2-4446-8D02-CDBA1DBDCF99"),InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]interface Properties {
  [PreserveSig]int GetCount(out uint count);
  [PreserveSig]int GetAt(uint index,out Key key);
  [PreserveSig]int GetValue(ref Key key,out Variant value);
 }
 [ComImport,Guid("C02216F6-8C67-4B5B-9D00-D008E73E0064"),InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]interface Meter {
  [PreserveSig]int GetPeakValue(out float peak);
 }
 public class Endpoint {public string Direction{get;set;}public string Role{get;set;}public string Name{get;set;}public string Id{get;set;}public uint State{get;set;}public float? Peak{get;set;}public int Error{get;set;}}
 public static class ReadOnlyDevices {
  [DllImport("ole32.dll")]static extern int PropVariantClear(ref Variant variant);
  public static Endpoint[] Read(int milliseconds){
   var enumerator=(Enumerator)(object)new EnumeratorClass();var rows=new List<Endpoint>();var meters=new Dictionary<string,Meter>();
   for(int flow=0;flow<2;flow++)for(int role=0;role<3;role++){
    Device device;int result=enumerator.GetDefaultAudioEndpoint(flow,role,out device);
    var row=new Endpoint{Direction=flow==0?"Output":"Input",Role=new[]{"Console","Multimedia","Communications"}[role],Error=result};rows.Add(row);if(result<0)continue;
    string id;uint state;device.GetId(out id);device.GetState(out state);row.Id=id;row.State=state;
    Properties properties;Marshal.ThrowExceptionForHR(device.OpenPropertyStore(0,out properties));
    var key=new Key{format=new Guid("A45C254E-DF1C-4EFD-8020-67D146A850E0"),id=14};Variant value;
    Marshal.ThrowExceptionForHR(properties.GetValue(ref key,out value));try{row.Name=value.type==31?Marshal.PtrToStringUni(value.pointer):"Unknown";}finally{PropVariantClear(ref value);Marshal.FinalReleaseComObject(properties);}
    if(milliseconds>0&&!meters.ContainsKey(id)){var iid=new Guid("C02216F6-8C67-4B5B-9D00-D008E73E0064");object meter;int code=device.Activate(ref iid,23,IntPtr.Zero,out meter);if(code>=0)meters[id]=(Meter)meter;}
    Marshal.FinalReleaseComObject(device);
   }
   for(int elapsed=0;elapsed<milliseconds;elapsed+=50){foreach(var entry in meters){float peak;if(entry.Value.GetPeakValue(out peak)>=0)foreach(var row in rows)if(row.Id==entry.Key)row.Peak=Math.Max(row.Peak??0,peak);}Thread.Sleep(50);}
   foreach(var meter in meters.Values)Marshal.FinalReleaseComObject(meter);Marshal.FinalReleaseComObject(enumerator);return rows.ToArray();
  }
 }
}
'@
[Mailuo.AudioCheck.ReadOnlyDevices]::Read($SampleMilliseconds) | ConvertTo-Json -Depth 4
