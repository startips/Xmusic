using System.Text.Json.Nodes;
using Xmusic.Core.MusicSdk;
using Xmusic.Core.Storage;
using Xunit;

namespace Xmusic.Core.Tests;

public sealed class TrackCodecTests
{
    [Theory]
    [InlineData("""{"id":"wy_123","source":"wy","name":"Song","meta":{"songId":123}}""", "123")]
    [InlineData("""{"id":"wy_123","source":"wy","name":"Song","songId":"wy_123"}""", "123")]
    [InlineData("""{"id":"tx_mid_1","source":"tx","name":"Song"}""", "mid_1")]
    [InlineData("""{"id":"kw_7","source":"kw","name":"Song","meta":{"songId":"kw_7"}}""", "kw_7")]
    [InlineData("""{"id":"custom","name":"Song","songmid":"mid"}""", "mid")]
    [InlineData("""{"id":"custom","name":"Song","songId":"old","meta":{"songId":"001"}}""", "001")]
    public void PlatformIdIsIndependentOfQueueId(string json, string expected)
    {
        var track = TrackJsonCodec.Deserialize(json)!;
        Assert.Equal(expected, track.SongId);
        Assert.Equal(expected, TrackJsonCodec.ToJsonObject(track)["meta"]!["songId"]!.GetValue<string>());
        Assert.Equal(expected, MusicSdkService.ToNativeTrack(track).songId);
    }

    [Fact]
    public void TxAndMgMetadataSurviveNativeAndStorageRoundTrip()
    {
        var json = JsonNode.Parse("""
            {"id":"tx_mid","source":"tx","name":"Song","interval":"04:10",
             "meta":{"songId":"mid","id":12345,"albumMid":"album","strMediaMid":"media",
                     "albumId":456,"hash":"content","_qualitys":{"flac32bit":{"hash":"q"}}}}
            """)!.AsObject();
        var tx = TrackJsonCodec.FromJsonObject(json)!;
        var native = MusicSdkService.ToNativeTrack(tx);
        Assert.Equal("12345", native.txSongId);
        Assert.Equal(250, native.durationSec);
        Assert.Equal("flac24bit", Assert.Single(native.qualities).qualityType);
        var meta = TrackJsonCodec.ToJsonObject(MusicSdkService.FromNativeTrack(native))["meta"]!;
        Assert.Equal("12345", meta["id"]!.GetValue<string>());
        Assert.Equal("456", meta["albumId"]!.GetValue<string>());
        Assert.Equal("album", meta["albumMid"]!.GetValue<string>());
        Assert.Equal("media", meta["strMediaMid"]!.GetValue<string>());
        Assert.Equal("content", meta["hash"]!.GetValue<string>());
        Assert.Equal("q", meta["qualitys"]![0]!["hash"]!.GetValue<string>());
        Assert.Equal("q", meta["_qualitys"]!["flac24bit"]!["hash"]!.GetValue<string>());

        var mg = native with { id = "mg_7", source = "mg", songId = "7", copyrightId = "c",
            lrcUrl = "a.lrc", mrcUrl = "a.mrc", trcUrl = "a.trc" };
        string serialized = TrackJsonCodec.Serialize(MusicSdkService.FromNativeTrack(mg));
        var restored = MusicSdkService.ToNativeTrack(TrackJsonCodec.Deserialize(serialized)!);
        Assert.Equal(("c", "a.lrc", "a.mrc", "a.trc"), (restored.copyrightId, restored.lrcUrl, restored.mrcUrl, restored.trcUrl));
    }
}
