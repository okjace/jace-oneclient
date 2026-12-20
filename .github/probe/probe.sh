#!/bin/bash
# Temporary: prints Minecraft's and Fabric API's signatures that Jace Server Mods uses.
set +e
for mc in 26.3 26.4; do
  echo "################ $mc"
  jars=$(find ~/.gradle "$GITHUB_WORKSPACE" -name '*.jar' 2>/dev/null | grep -i minecraft | grep "$mc" | grep -v sources)
  echo "$jars"
  cp=$(echo "$jars" | tr '\n' ':')
  fab=$(find ~/.gradle -name '*.jar' 2>/dev/null | grep -E 'fabric-networking-api-v1|fabric-lifecycle-events|fabric-command-api-v2' | grep -v sources | tr '\n' ':')
  for c in net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl \
    'net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl$PackConfirmScreen' \
    'net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl$PackConfirmScreen$PendingRequest' \
    net.minecraft.network.protocol.common.ClientboundResourcePackPushPacket \
    net.minecraft.network.protocol.common.ServerboundResourcePackPacket \
    'net.minecraft.network.protocol.common.ServerboundResourcePackPacket$Action' \
    net.minecraft.client.multiplayer.ServerData 'net.minecraft.client.multiplayer.ServerData$ServerPackStatus' \
    net.minecraft.client.resources.server.DownloadedPackSource \
    net.minecraft.client.gui.screens.Screen net.minecraft.client.gui.GuiGraphicsExtractor \
    net.minecraft.client.multiplayer.ClientPacketListener net.minecraft.client.gui.screens.ConfirmScreen \
    net.minecraft.client.input.KeyEvent net.minecraft.client.multiplayer.ServerList \
    net.fabricmc.fabric.api.client.networking.v1.C2SPlayChannelEvents \
    'net.fabricmc.fabric.api.client.networking.v1.C2SPlayChannelEvents$Register' \
    net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents \
    'net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents$Join' \
    'net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking$PlayPayloadHandler' \
    'net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking$Context' \
    net.minecraft.SharedConstants net.minecraft.WorldVersion; do
    echo "======== $c"; javap -p -cp "$cp$fab" "$c" 2>&1 | head -150
  done
  echo "======== CODE handleResourcePackPush / showServerPackPrompt / PackConfirmScreen"
  javap -p -c -cp "$cp" net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl 2>&1 | awk '/handleResourcePackPush|showServerPackPrompt|addOrUpdatePackPrompt|lambda\$/{p=1} p{print} /^$/{p=0}' | head -300
  javap -p -c -cp "$cp" 'net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl$PackConfirmScreen' 2>&1 | head -200
  echo "======== Minecraft (stop/screen/server)"
  javap -p -cp "$cp" net.minecraft.client.Minecraft 2>&1 | grep -iE 'stop|screen|server|connection|disconnect|execute|isRunning|delayCrash|getCurrent|gui ' | head -60
  javap -p -cp "$cp" net.minecraft.client.gui.Gui 2>&1 | grep -iE 'screen' | head
done
